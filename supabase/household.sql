-- FreshTrack Household Schema, Constraints, RLS Policies & RPC Functions


-- 1. Tables & Unique Constraints
create table if not exists public.households (
  id uuid primary key default gen_random_uuid(),
  name text not null,
  invite_code text not null,
  created_by uuid not null references auth.users(id) on delete cascade,
  created_at timestamptz not null default now(),
  constraint households_invite_code_key unique (invite_code)
);

create table if not exists public.household_members (
  household_id uuid not null references public.households(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  role text not null default 'member' check (role in ('owner', 'member')),
  joined_at timestamptz not null default now(),
  primary key (household_id, user_id),
  constraint household_members_user_id_key unique (user_id)
);

alter table public.products
  add column if not exists household_id uuid references public.households(id) on delete set null;

alter table public.shopping_items
  add column if not exists household_id uuid references public.households(id) on delete set null;

-- 2. RLS Helper Functions
create or replace function public.is_household_member(p_household_id uuid)
returns boolean
language sql
security definer
stable
set search_path = public
as $$
  select exists (
    select 1
    from public.household_members
    where household_id = p_household_id
      and user_id = auth.uid()
  );
$$;

create or replace function public.is_household_owner(p_household_id uuid)
returns boolean
language sql
security definer
stable
set search_path = public
as $$
  select exists (
    select 1
    from public.household_members
    where household_id = p_household_id
      and user_id = auth.uid()
      and role = 'owner'
  );
$$;

-- 3. Enable Row-Level Security
alter table public.households enable row level security;
alter table public.household_members enable row level security;
alter table public.products enable row level security;
alter table public.shopping_items enable row level security;

-- 4. Policies: households
drop policy if exists "Authenticated users can create households" on public.households;
create policy "Authenticated users can create households"
on public.households
for insert
to authenticated
with check (created_by = auth.uid());

drop policy if exists "Members can view their household" on public.households;
create policy "Members can view their household"
on public.households
for select
to authenticated
using (is_household_member(id) or created_by = auth.uid());

drop policy if exists "Owners can update their household" on public.households;
create policy "Owners can update their household"
on public.households
for update
to authenticated
using (is_household_owner(id))
with check (is_household_owner(id));

drop policy if exists "Owners can delete their household" on public.households;
create policy "Owners can delete their household"
on public.households
for delete
to authenticated
using (is_household_owner(id));

-- 5. Policies: household_members
drop policy if exists "Creators can add themselves as household owner" on public.household_members;
create policy "Creators can add themselves as household owner"
on public.household_members
for insert
to authenticated
with check (
  user_id = auth.uid()
  and role = 'owner'
  and exists (
    select 1
    from public.households h
    where h.id = household_id
      and h.created_by = auth.uid()
  )
);

drop policy if exists "Members can view household members" on public.household_members;
create policy "Members can view household members"
on public.household_members
for select
to authenticated
using (is_household_member(household_id));

drop policy if exists "Owners can update member roles" on public.household_members;
create policy "Owners can update member roles"
on public.household_members
for update
to authenticated
using (is_household_owner(household_id))
with check (is_household_owner(household_id));

drop policy if exists "Members can leave or owners can remove" on public.household_members;
create policy "Members can leave or owners can remove"
on public.household_members
for delete
to authenticated
using (user_id = auth.uid() or is_household_owner(household_id));

-- 6. Policies: products & shopping_items (personal vs. household scope)
drop policy if exists "Users can access personal or household products" on public.products;
create policy "Users can access personal or household products"
on public.products
for all
to authenticated
using (
  (household_id is null and user_id = auth.uid())
  or (household_id is not null and is_household_member(household_id))
)
with check (
  (household_id is null and user_id = auth.uid())
  or (household_id is not null and is_household_member(household_id))
);

drop policy if exists "Users can access personal or household shopping_items" on public.shopping_items;
create policy "Users can access personal or household shopping_items"
on public.shopping_items
for all
to authenticated
using (
  (household_id is null and user_id = auth.uid())
  or (household_id is not null and is_household_member(household_id))
)
with check (
  (household_id is null and user_id = auth.uid())
  or (household_id is not null and is_household_member(household_id))
);

-- 7. RPC: Join Household by Invite Code
create or replace function public.join_household(p_code text)
returns public.households
language plpgsql
security definer
set search_path = public
as $$
declare
  target_household public.households;
  existing_household_id uuid;
begin
  if auth.uid() is null then
    raise exception 'Not authenticated';
  end if;

  select * into target_household
  from public.households
  where upper(trim(invite_code)) = upper(trim(p_code))
  limit 1;

  if target_household.id is null then
    raise exception 'Invalid invite code';
  end if;

  select household_id into existing_household_id
  from public.household_members
  where user_id = auth.uid()
  limit 1;

  if existing_household_id is not null then
    if existing_household_id = target_household.id then
      return target_household;
    else
      raise exception 'You are already a member of another household';
    end if;
  end if;

  insert into public.household_members (household_id, user_id, role)
  values (target_household.id, auth.uid(), 'member');

  return target_household;
end;
$$;

revoke all on function public.join_household(text) from public;
revoke all on function public.join_household(text) from anon;
grant execute on function public.join_household(text) to authenticated;

-- 8. RPC: Leave Household (auto-promotes oldest member if last owner leaves)
create or replace function public.leave_household()
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
  v_household_id uuid;
  v_role text;
  v_other_owners int;
  v_next_owner_id uuid;
  v_remaining_members int;
begin
  if auth.uid() is null then
    raise exception 'Not authenticated';
  end if;

  select household_id, role
  into v_household_id, v_role
  from public.household_members
  where user_id = auth.uid()
  limit 1;

  if v_household_id is null then
    raise exception 'You are not in a household';
  end if;

  if v_role = 'owner' then
    select count(*) into v_other_owners
    from public.household_members
    where household_id = v_household_id
      and user_id <> auth.uid()
      and role = 'owner';

    if v_other_owners = 0 then
      select user_id into v_next_owner_id
      from public.household_members
      where household_id = v_household_id
        and user_id <> auth.uid()
      order by joined_at asc, user_id asc
      limit 1;

      if v_next_owner_id is not null then
        update public.household_members
        set role = 'owner'
        where household_id = v_household_id
          and user_id = v_next_owner_id;
      end if;
    end if;
  end if;

  delete from public.household_members
  where household_id = v_household_id
    and user_id = auth.uid();

  select count(*) into v_remaining_members
  from public.household_members
  where household_id = v_household_id;

  if v_remaining_members = 0 then
    update public.products
    set household_id = null
    where household_id = v_household_id;

    update public.shopping_items
    set household_id = null
    where household_id = v_household_id;

    delete from public.households
    where id = v_household_id;
  end if;
end;
$$;

revoke all on function public.leave_household() from public;
revoke all on function public.leave_household() from anon;
grant execute on function public.leave_household() to authenticated;