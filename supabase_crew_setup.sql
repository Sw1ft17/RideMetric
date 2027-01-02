-- RideMetric 0.0.4: private Crew Up channels. Run this whole file in the Supabase SQL Editor.
-- Also: enable Anonymous Sign-Ins, and once every rider has this build,
-- turn OFF "Allow public access" under Realtime settings.

create table if not exists public.crew_rooms (
  code text primary key,
  owner uuid not null,
  created_at timestamptz not null default now()
);
create table if not exists public.crew_members (
  code text not null references public.crew_rooms(code) on delete cascade,
  user_id uuid not null,
  primary key (code, user_id)
);
-- No policies on purpose: clients can only go through the functions below.
alter table public.crew_rooms enable row level security;
alter table public.crew_members enable row level security;

create or replace function public.create_crew(p_code text) returns void
language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null or p_code !~ '^[A-Z0-9]{6}$' then raise exception 'not allowed'; end if;
  delete from public.crew_rooms where created_at < now() - interval '24 hours';
  insert into public.crew_rooms (code, owner) values (p_code, auth.uid()) on conflict (code) do nothing;
  if not exists (select 1 from public.crew_rooms where code = p_code and owner = auth.uid()) then
    raise exception 'code in use';
  end if;
  insert into public.crew_members values (p_code, auth.uid()) on conflict do nothing;
end $$;

create or replace function public.join_crew(p_code text) returns void
language plpgsql security definer set search_path = '' as $$
begin
  if auth.uid() is null or not exists (
    select 1 from public.crew_rooms where code = p_code and created_at > now() - interval '24 hours'
  ) then raise exception 'room not found'; end if;
  insert into public.crew_members values (p_code, auth.uid()) on conflict do nothing;
end $$;

create or replace function public.is_crew_member(p_topic text) returns boolean
language sql stable security definer set search_path = '' as $$
  select exists (
    select 1 from public.crew_members m join public.crew_rooms r using (code)
    where 'crew:' || m.code = p_topic and m.user_id = auth.uid()
      and r.created_at > now() - interval '24 hours'
  );
$$;

revoke execute on function public.create_crew(text), public.join_crew(text), public.is_crew_member(text) from public, anon;
grant execute on function public.create_crew(text), public.join_crew(text), public.is_crew_member(text) to authenticated;

drop policy if exists "Crew Up riders can receive broadcast and presence" on realtime.messages;
drop policy if exists "Crew Up riders can send broadcast and presence" on realtime.messages;

create policy "Crew Up riders can receive broadcast and presence"
on realtime.messages for select to authenticated
using (extension in ('broadcast', 'presence') and public.is_crew_member(realtime.topic()));

create policy "Crew Up riders can send broadcast and presence"
on realtime.messages for insert to authenticated
with check (extension in ('broadcast', 'presence') and public.is_crew_member(realtime.topic()));
