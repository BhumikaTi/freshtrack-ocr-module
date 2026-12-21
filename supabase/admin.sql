-- 1. Admin allowlist table
create table if not exists public.app_admins (
  user_id uuid primary key references auth.users(id) on delete cascade,
  note text,
  created_at timestamptz not null default now()
);

alter table public.app_admins enable row level security;

revoke all on public.app_admins from anon;
revoke insert, update, delete on public.app_admins from authenticated;
grant select on public.app_admins to authenticated;

drop policy if exists "Users can check own admin status" on public.app_admins;
create policy "Users can check own admin status"
  on public.app_admins
  for select
  to authenticated
  using (auth.uid() = user_id);

-- 2. Admin helper function (safe to call from RLS and from JS client)
create or replace function public.is_admin()
returns boolean
language sql
stable
security definer
set search_path = public
as $$
  select exists (
    select 1
    from public.app_admins
    where user_id = auth.uid()
  );
$$;

revoke all on function public.is_admin() from public, anon;
grant execute on function public.is_admin() to authenticated;

-- 3. Master Data table: food categories
create table if not exists public.categories (
  id uuid primary key default gen_random_uuid(),
  name text not null unique,
  default_shelf_life_days integer
    check (default_shelf_life_days is null or default_shelf_life_days > 0),
  is_active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

alter table public.categories enable row level security;

revoke all on public.categories from anon;
grant select, insert, update, delete on public.categories to authenticated;

drop policy if exists "Read active categories or all as admin" on public.categories;
create policy "Read active categories or all as admin"
  on public.categories
  for select
  to authenticated
  using (is_active = true or public.is_admin());

drop policy if exists "Admins can insert categories" on public.categories;
create policy "Admins can insert categories"
  on public.categories
  for insert
  to authenticated
  with check (public.is_admin());

drop policy if exists "Admins can update categories" on public.categories;
create policy "Admins can update categories"
  on public.categories
  for update
  to authenticated
  using (public.is_admin())
  with check (public.is_admin());

drop policy if exists "Admins can delete categories" on public.categories;
create policy "Admins can delete categories"
  on public.categories
  for delete
  to authenticated
  using (public.is_admin());

-- Starter categories (approximate default shelf-life days; editable in portal)
insert into public.categories (name, default_shelf_life_days)
values
  ('Dairy', 7),
  ('Vegetables', 7),
  ('Fruits', 5),
  ('Bakery', 4),
  ('Meat & Seafood', 3),
  ('Beverages', 30),
  ('Grains & Pulses', 180),
  ('Condiments & Spices', 180),
  ('Snacks', 60),
  ('Frozen', 90),
  ('Other', 14)
on conflict (name) do nothing;

-- Auto-update updated_at on categories
create or replace function public.set_categories_updated_at()
returns trigger
language plpgsql
set search_path = public
as $$
begin
  new.updated_at := now();
  return new;
end;
$$;

revoke all on function public.set_categories_updated_at() from public, anon, authenticated;

drop trigger if exists trg_categories_updated_at on public.categories;
create trigger trg_categories_updated_at
  before update on public.categories
  for each row
  execute function public.set_categories_updated_at();

-- 4. System Logs table (Developer Log tab)
create table if not exists public.system_logs (
  id uuid primary key default gen_random_uuid(),
  event_type text not null,
  actor_id uuid references auth.users(id) on delete set null,
  target_type text,
  target_id text,
  details jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);

create index if not exists idx_system_logs_created_at
  on public.system_logs (created_at desc);

alter table public.system_logs enable row level security;

revoke all on public.system_logs from anon;
revoke insert, update, delete on public.system_logs from authenticated;
grant select on public.system_logs to authenticated;

drop policy if exists "Admins can read system logs" on public.system_logs;
create policy "Admins can read system logs"
  on public.system_logs
  for select
  to authenticated
  using (public.is_admin());

-- Auto-log any admin category changes into system_logs
create or replace function public.log_category_change()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
  if tg_op = 'INSERT' then
    insert into public.system_logs (event_type, actor_id, target_type, target_id, details)
    values (
      'category_created',
      auth.uid(),
      'category',
      new.id::text,
      jsonb_build_object(
        'name', new.name,
        'default_shelf_life_days', new.default_shelf_life_days,
        'is_active', new.is_active
      )
    );
    return new;
  elsif tg_op = 'UPDATE' then
    insert into public.system_logs (event_type, actor_id, target_type, target_id, details)
    values (
      'category_updated',
      auth.uid(),
      'category',
      new.id::text,
      jsonb_build_object(
        'before', jsonb_build_object(
          'name', old.name,
          'default_shelf_life_days', old.default_shelf_life_days,
          'is_active', old.is_active
        ),
        'after', jsonb_build_object(
          'name', new.name,
          'default_shelf_life_days', new.default_shelf_life_days,
          'is_active', new.is_active
        )
      )
    );
    return new;
  elsif tg_op = 'DELETE' then
    insert into public.system_logs (event_type, actor_id, target_type, target_id, details)
    values (
      'category_deleted',
      auth.uid(),
      'category',
      old.id::text,
      jsonb_build_object(
        'name', old.name,
        'default_shelf_life_days', old.default_shelf_life_days,
        'is_active', old.is_active
      )
    );
    return old;
  end if;
  return null;
end;
$$;

revoke all on function public.log_category_change() from public, anon, authenticated;

drop trigger if exists trg_log_category_change on public.categories;
create trigger trg_log_category_change
  after insert or update or delete on public.categories
  for each row
  execute function public.log_category_change();

-- 5. RPC: Overview dashboard stats (aggregates only; no private item names)
create or replace function public.admin_get_overview_stats()
returns jsonb
language plpgsql
stable
security definer
set search_path = public
as $$
begin
  if not public.is_admin() then
    raise exception 'Admin access required' using errcode = '42501';
  end if;

  return jsonb_build_object(
    'total_users', (select count(*) from auth.users),
    'total_admins', (select count(*) from public.app_admins),
    'total_households', (select count(*) from public.households),
    'users_in_households', (select count(distinct user_id) from public.household_members),
    'total_products', (select count(*) from public.products),
    'shared_products', (select count(*) from public.products where household_id is not null),
    'personal_products', (select count(*) from public.products where household_id is null),
    'total_shopping_items', (select count(*) from public.shopping_items),
    'active_categories', (select count(*) from public.categories where is_active = true),
    'total_logs', (select count(*) from public.system_logs)
  );
end;
$$;

revoke all on function public.admin_get_overview_stats() from public, anon;
grant execute on function public.admin_get_overview_stats() to authenticated;

-- 6. RPC: User directory (assumes current single-household-per-user schema)
create or replace function public.admin_list_users()
returns table (
  user_id uuid,
  email text,
  created_at timestamptz,
  last_sign_in_at timestamptz,
  is_admin boolean,
  household_id uuid,
  household_name text,
  household_role text
)
language plpgsql
stable
security definer
set search_path = public
as $$
begin
  if not public.is_admin() then
    raise exception 'Admin access required' using errcode = '42501';
  end if;

  return query
  select
    u.id,
    u.email::text,
    u.created_at,
    u.last_sign_in_at,
    (aa.user_id is not null) as is_admin,
    hm.household_id,
    h.name::text as household_name,
    hm.role::text as household_role
  from auth.users u
  left join public.app_admins aa on aa.user_id = u.id
  left join public.household_members hm on hm.user_id = u.id
  left join public.households h on h.id = hm.household_id
  order by u.created_at desc;
end;
$$;

revoke all on function public.admin_list_users() from public, anon;
grant execute on function public.admin_list_users() to authenticated;

-- 7. RPC: Household directory with member & item counts
create or replace function public.admin_list_households()
returns table (
  household_id uuid,
  name text,
  invite_code text,
  created_by uuid,
  creator_email text,
  member_count bigint,
  product_count bigint,
  shopping_item_count bigint,
  created_at timestamptz
)
language plpgsql
stable
security definer
set search_path = public
as $$
begin
  if not public.is_admin() then
    raise exception 'Admin access required' using errcode = '42501';
  end if;

  return query
  select
    h.id,
    h.name::text,
    h.invite_code::text,
    h.created_by,
    u.email::text as creator_email,
    (select count(*) from public.household_members hm where hm.household_id = h.id) as member_count,
    (select count(*) from public.products p where p.household_id = h.id) as product_count,
    (select count(*) from public.shopping_items s where s.household_id = h.id) as shopping_item_count,
    h.created_at
  from public.households h
  left join auth.users u on u.id = h.created_by
  order by h.created_at desc;
end;
$$;

revoke all on function public.admin_list_households() from public, anon;
grant execute on function public.admin_list_households() to authenticated;

-- 8. RPC: Recent developer / system logs
create or replace function public.admin_list_system_logs(p_limit integer default 50)
returns table (
  id uuid,
  event_type text,
  actor_id uuid,
  actor_email text,
  target_type text,
  target_id text,
  details jsonb,
  created_at timestamptz
)
language plpgsql
stable
security definer
set search_path = public
as $$
begin
  if not public.is_admin() then
    raise exception 'Admin access required' using errcode = '42501';
  end if;

  return query
  select
    l.id,
    l.event_type,
    l.actor_id,
    u.email::text as actor_email,
    l.target_type,
    l.target_id,
    l.details,
    l.created_at
  from public.system_logs l
  left join auth.users u on u.id = l.actor_id
  order by l.created_at desc
  limit least(greatest(coalesce(p_limit, 50), 1), 200);
end;
$$;

revoke all on function public.admin_list_system_logs(integer) from public, anon;
grant execute on function public.admin_list_system_logs(integer) to authenticated;
