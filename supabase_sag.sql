-- 이도측정 앱(SagMeasure) ↔ 3D 기별관리 연동: 이도 측정 결과 표
-- Supabase › SQL Editor 에 전부 붙여넣고 Run 한 번. 여러 번 실행해도 괜찮아요.
-- 먼저 supabase_auth.sql(회원·승인)이 실행돼 있어야 해요. 선로·사진 데이터는 건드리지 않아요.
-- 보기: 누구나 (3D 기별관리와 같음) · 올리기: 승인된 회원 · 지우기: 올린 사람 또는 관리자

create table if not exists public.tower3d_sag (
  id          bigserial primary key,
  client_key  text unique not null,              -- 앱이 만든 고유번호 (같은 측정이 두 번 올라가지 않게)
  line_id     text,                              -- 3D 기별관리 선로 id (목록에서 골랐을 때)
  line_name   text not null default '',
  kv          int,
  span_from   text,                              -- 경간 시작 철탑 번호 (예: 12)
  span_to     text,                              -- 경간 끝 철탑 번호 (예: 13)
  span_label  text not null default '',          -- 앱에 적힌 선로명/경간 그대로
  phase       text not null default '',
  sag         numeric not null,                  -- 경간 중앙 이도 (m)
  sag_err     numeric,
  span_len    numeric,
  dh          numeric,
  ratio       numeric,                           -- 이도/경간 (%)
  air_t       numeric,
  weather     text,
  conductor   text,
  spacer      int,
  survey      numeric,                           -- 측량기 이도 (비교용)
  worker      text,
  memo        text,
  mode        text,
  app_ver     text,
  measured_at timestamptz not null,
  data        jsonb,                             -- ①②③ 측정점 원본
  created_by  uuid default auth.uid() references auth.users(id) on delete set null,
  created_at  timestamptz not null default now()
);
create index if not exists tower3d_sag_line on public.tower3d_sag(line_id, measured_at desc);

alter table public.tower3d_sag enable row level security;
grant select on public.tower3d_sag to anon, authenticated;
grant insert, update, delete on public.tower3d_sag to authenticated;
grant usage, select on sequence public.tower3d_sag_id_seq to authenticated;

drop policy if exists "tower3d sag read"   on public.tower3d_sag;
drop policy if exists "tower3d sag insert" on public.tower3d_sag;
drop policy if exists "tower3d sag update" on public.tower3d_sag;
drop policy if exists "tower3d sag delete" on public.tower3d_sag;
create policy "tower3d sag read"   on public.tower3d_sag for select to anon, authenticated using (true);
create policy "tower3d sag insert" on public.tower3d_sag for insert to authenticated
  with check (public.tower3d_is_member() and created_by = auth.uid());
create policy "tower3d sag update" on public.tower3d_sag for update to authenticated
  using (public.tower3d_is_member() and (created_by = auth.uid() or public.tower3d_is_admin()))
  with check (public.tower3d_is_member());
create policy "tower3d sag delete" on public.tower3d_sag for delete to authenticated
  using (created_by = auth.uid() or public.tower3d_is_admin());
