-- 3D 기별관리 v21.88: 순시 중 위치 공유 + 🆘 응급 신호
-- Supabase › SQL Editor 에 전부 붙여넣고 Run 한 번. 여러 번 실행해도 괜찮아요.
-- 먼저 supabase_auth.sql(회원·승인)이 실행돼 있어야 해요. 선로·사진 데이터는 건드리지 않아요.
-- 직원 위치는 민감한 정보라서 보기도 '승인된 회원'만 할 수 있어요 (비회원·보기 전용은 못 봄).
-- 위치는 순시 중이거나 응급 신호를 보냈을 때만 올라가고, 한 사람당 한 줄(마지막 위치)만 남아요.

create table if not exists public.tower3d_live (
  user_id    uuid primary key default auth.uid() references auth.users(id) on delete cascade,
  name       text not null default '',
  phone      text not null default '',              -- 응급 때 동료가 걸 수 있는 번호 (선택)
  line_id    text,
  line_name  text not null default '',
  lat        double precision,
  lng        double precision,
  acc        real,                                   -- 위치 정확도 (m)
  status     text not null default 'patrol' check (status in ('patrol','sos','off')),
  sos_at     timestamptz,
  sos_reason text not null default '',
  ack_name   text not null default '',               -- 응급 신호를 확인한 사람
  ack_at     timestamptz,
  updated_at timestamptz not null default now()
);

alter table public.tower3d_live enable row level security;
revoke all on public.tower3d_live from anon;
grant select, insert, update, delete on public.tower3d_live to authenticated;

drop policy if exists "tower3d live read"   on public.tower3d_live;
drop policy if exists "tower3d live insert" on public.tower3d_live;
drop policy if exists "tower3d live update" on public.tower3d_live;
drop policy if exists "tower3d live delete" on public.tower3d_live;
create policy "tower3d live read"   on public.tower3d_live for select to authenticated
  using (public.tower3d_is_member());
create policy "tower3d live insert" on public.tower3d_live for insert to authenticated
  with check (public.tower3d_is_member() and user_id = auth.uid());
create policy "tower3d live update" on public.tower3d_live for update to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());
create policy "tower3d live delete" on public.tower3d_live for delete to authenticated
  using (user_id = auth.uid() or public.tower3d_is_admin());

-- 다른 직원의 응급 신호에 "확인(출동 중)" 표시만 남기는 함수 (위치·상태는 못 바꿈)
create or replace function public.tower3d_live_ack(p_uid uuid, p_name text) returns void
language plpgsql security definer set search_path = public as $$
begin
  if not public.tower3d_is_member() then raise exception '승인된 회원만 할 수 있어요'; end if;
  update public.tower3d_live set ack_name = coalesce(p_name, ''), ack_at = now()
   where user_id = p_uid and status = 'sos';
end $$;
grant execute on function public.tower3d_live_ack(uuid, text) to authenticated;

-- 응급 신호가 바로 뜨도록 실시간 알림에 넣기 (이미 들어 있으면 건너뜀)
do $$ begin
  if not exists (select 1 from pg_publication_tables where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'tower3d_live') then
    execute 'alter publication supabase_realtime add table public.tower3d_live';
  end if;
exception when undefined_object then null;
end $$;
