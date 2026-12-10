-- FreshTrack household operations. Run as the project owner after review.
-- Reuses the existing UUID household tables and their SELECT policies.
-- No existing inventory is moved. All changes below run in one transaction.
begin;

create unique index if not exists ft_one_household_per_user
  on public.household_members(user_id);
create unique index if not exists ft_household_invite_code
  on public.households(upper(invite_code));

-- Membership changes must verify an invitation/owner on the server, not just user_id.
-- Existing read policies stay in place; writes go through the atomic functions below.
revoke insert, update, delete on public.household_members from public, anon, authenticated;
revoke insert, update, delete on public.households from public, anon, authenticated;
grant select on public.households, public.household_members to authenticated;

create or replace function public.ft_create_household(p_name text)
returns uuid language plpgsql security definer set search_path = '' as $$
declare
  actor uuid := auth.uid();
  home uuid := gen_random_uuid();
  code text := upper(substr(replace(gen_random_uuid()::text, '-', ''), 1, 12));
begin
  if actor is null then raise exception 'Please log in first.'; end if;
  if p_name is null or char_length(trim(p_name)) not between 1 and 60 then
    raise exception 'Use a household name between 1 and 60 characters.';
  end if;
  perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(actor::text, 0));
  if exists(select 1 from public.household_members where user_id = actor) then
    raise exception 'You already belong to a household.';
  end if;
  insert into public.households(id, name, invite_code, created_by, created_at)
    values(home, trim(p_name), code, actor, now());
  insert into public.household_members(household_id, user_id, role, joined_at)
    values(home, actor, 'owner', now());
  return home;
end;
$$;

create or replace function public.ft_join_household(p_invite_code text)
returns uuid language plpgsql security definer set search_path = '' as $$
declare actor uuid := auth.uid(); home uuid;
begin
  if actor is null then raise exception 'Please log in first.'; end if;
  perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(actor::text, 0));
  select id into home from public.households
    where upper(invite_code) = upper(trim(p_invite_code)) for update;
  if home is null then raise exception 'That invite code is invalid or has changed.'; end if;
  if exists(select 1 from public.household_members where user_id = actor and household_id = home) then
    return home; -- Retrying a successful join is safe.
  end if;
  if exists(select 1 from public.household_members where user_id = actor) then
    raise exception 'Leave your current household before joining another.';
  end if;
  insert into public.household_members(household_id, user_id, role, joined_at)
    values(home, actor, 'member', now()); -- The caller cannot choose an owner role.
  return home;
end;
$$;

create or replace function public.ft_manage_household(
  p_action text, p_name text default null, p_member_id uuid default null
)
returns void language plpgsql security definer set search_path = '' as $$
declare actor uuid := auth.uid(); home uuid; actor_role text;
begin
  if actor is null then raise exception 'Please log in first.'; end if;
  perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(actor::text, 0));
  select household_id into home from public.household_members where user_id = actor;
  if home is null then raise exception 'You are not in a household.'; end if;
  perform 1 from public.households where id = home for update;
  -- Read the role after acquiring the household lock (another owner may have changed it).
  select role into actor_role from public.household_members
    where household_id = home and user_id = actor;
  if actor_role is null then raise exception 'You are no longer a household member.'; end if;
  if p_action = 'leave' then
    if actor_role = 'owner' then
      raise exception 'Transfer ownership before leaving, or delete the household.';
    end if;
    delete from public.household_members where household_id = home and user_id = actor;
    return;
  end if;
  if actor_role <> 'owner' then raise exception 'Only the household owner can do that.'; end if;
  case p_action
    when 'rename' then
      if p_name is null or char_length(trim(p_name)) not between 1 and 60 then
        raise exception 'Use a household name between 1 and 60 characters.';
      end if;
      update public.households set name = trim(p_name) where id = home;
    when 'rotate' then
      update public.households
        set invite_code = upper(substr(replace(gen_random_uuid()::text, '-', ''), 1, 12))
        where id = home;
    when 'remove', 'transfer' then
      if p_member_id is null or p_member_id = actor or not exists(
        select 1 from public.household_members where household_id = home and user_id = p_member_id
      ) then raise exception 'Choose another current household member.'; end if;
      if p_action = 'remove' then
        delete from public.household_members where household_id = home and user_id = p_member_id;
      else
        update public.household_members set role = 'member' where household_id = home and user_id = actor;
        update public.household_members set role = 'owner' where household_id = home and user_id = p_member_id;
        update public.households set created_by = p_member_id where id = home;
      end if;
    when 'delete' then
      -- Tombstone inventory first. If the existing FK sets household_id to NULL on deletion,
      -- these rows stay deleted rather than unexpectedly becoming personal inventory.
      update public.products set deleted_at = now(), updated_at = now(), household_id = null where household_id = home;
      update public.shopping_items set deleted_at = now(), updated_at = now(), household_id = null where household_id = home;
      delete from public.household_members where household_id = home;
      delete from public.households where id = home;
    else raise exception 'Unknown household action.';
  end case;
end;
$$;

create or replace function public.ft_household_members()
returns table(user_id uuid, display_name text, role text, joined_at timestamptz)
language sql stable security definer set search_path = '' as $$
  select m.user_id,
    coalesce(nullif(u.raw_user_meta_data->>'full_name', ''),
      nullif(u.raw_user_meta_data->>'name', ''), 'Member'),
    m.role, m.joined_at
  from public.household_members m
  join auth.users u on u.id = m.user_id
  where auth.uid() is not null and m.household_id in (
    select mine.household_id from public.household_members mine where mine.user_id = auth.uid()
  ) order by m.joined_at;
$$;

revoke all on function public.ft_create_household(text) from public, anon;
revoke all on function public.ft_join_household(text) from public, anon;
revoke all on function public.ft_manage_household(text, text, uuid) from public, anon;
revoke all on function public.ft_household_members() from public, anon;
grant execute on function public.ft_create_household(text) to authenticated;
grant execute on function public.ft_join_household(text) to authenticated;
grant execute on function public.ft_manage_household(text, text, uuid) to authenticated;
grant execute on function public.ft_household_members() to authenticated;

-- Keep record authors stable. Members can edit shared contents, but cannot take a
-- shared row into their personal inventory or move it to another household.
-- Owner-run functions (e.g. deleting a household) can still clear its cached scope.
create or replace function public.ft_guard_inventory_scope()
returns trigger language plpgsql security invoker set search_path = '' as $$
begin
  if current_user in ('authenticated', 'anon') and (
    new.user_id is distinct from old.user_id or
    (old.household_id is not null and new.household_id is distinct from old.household_id)
  ) then raise exception 'Shared inventory ownership cannot be changed.'; end if;
  return new;
end;
$$;
revoke all on function public.ft_guard_inventory_scope() from public, anon, authenticated;
drop trigger if exists ft_guard_product_scope on public.products;
create trigger ft_guard_product_scope before update on public.products
  for each row execute function public.ft_guard_inventory_scope();
drop trigger if exists ft_guard_shopping_scope on public.shopping_items;
create trigger ft_guard_shopping_scope before update on public.shopping_items
  for each row execute function public.ft_guard_inventory_scope();

notify pgrst, 'reload schema';
commit;
