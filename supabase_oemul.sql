-- 외물접촉 (중장비 송전선 접근경보) v21.99
-- Supabase › SQL Editor 에 전부 붙여넣고 Run 한 번. 여러 번 실행해도 괜찮아요.
-- 먼저 supabase_auth.sql(회원·승인)이 실행돼 있어야 해요. 선로·사진 데이터는 건드리지 않아요.
--
-- · 크레인·펌프카 기사 앱(crane.html)은 로그인 없이 씀. 선로 표를 직접 읽지 못하고,
--   서버 함수 oemul_span 이 "지금 위치에서 100m 안의 경간 하나(철탑 2기)"만 돌려줌 → 선로 전체 좌표는 폰에 안 감
-- · 기사가 [작업 예정]을 누르면 oemul_report 가 tower3d_equip 표에 한 줄 남김 (기기마다 한 줄, 마지막 상태)
-- · 보기·확인은 승인된 회원(직원)만 → 3D 기별관리 앱에 알림 띠·3D 표시·길찾기

create table if not exists public.tower3d_equip (
  id         uuid primary key default gen_random_uuid(),
  token_hash text unique not null,                    -- 기사 폰 표식(원문은 저장 안 함)
  eq         text not null default 'crane',           -- crane / pump / lift
  boom       real,                                    -- 붐 최대 길이 (m)
  lat        double precision,
  lng        double precision,
  acc        real,
  line_id    text,
  line_name  text not null default '',
  span       text not null default '',                -- 예: No.21→No.22
  dist_h     real,                                    -- 가장 가까운 경간까지 수평 거리 (m)
  clear_min  real,                                    -- 기사 앱이 계산한 붐~전선 최소 이격 (m)
  work       text not null default '',
  dur        text not null default '',
  phone      text not null default '',
  status     text not null default 'planned' check (status in ('planned','danger','done')),
  ack_name   text not null default '',
  ack_at     timestamptz,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

alter table public.tower3d_equip enable row level security;
revoke all on public.tower3d_equip from anon;
grant select, update, delete on public.tower3d_equip to authenticated;
drop policy if exists "oemul read"   on public.tower3d_equip;
drop policy if exists "oemul update" on public.tower3d_equip;
drop policy if exists "oemul delete" on public.tower3d_equip;
create policy "oemul read"   on public.tower3d_equip for select to authenticated using (public.tower3d_is_member());
create policy "oemul update" on public.tower3d_equip for update to authenticated using (public.tower3d_is_member()) with check (public.tower3d_is_member());
create policy "oemul delete" on public.tower3d_equip for delete to authenticated using (public.tower3d_is_admin());

-- 위치에서 가장 가까운 경간 찾기 (위치가 찍힌 철탑끼리 차례로 이음)
create or replace function public.oemul_nearest(p_lat double precision, p_lng double precision)
returns jsonb language plpgsql stable security definer set search_path = public as $$
declare
  r record; t jsonb; prev jsonb; best jsonb := null; bd double precision := 1e12;
  kx double precision := 111320 * cos(radians(p_lat)); kz double precision := 110574;
  x1 double precision; y1 double precision; x2 double precision; y2 double precision;
  dx double precision; dy double precision; u double precision; d double precision; L2 double precision;
begin
  for r in select id, data from public.tower3d_lines loop
    prev := null;
    for t in select value from jsonb_array_elements(coalesce(r.data->'towers','[]'::jsonb)) loop
      if jsonb_typeof(t->'gps') = 'array' and jsonb_array_length(t->'gps') = 2 then
        if prev is not null then
          x1 := ((prev->'gps'->>1)::float8 - p_lng) * kx; y1 := ((prev->'gps'->>0)::float8 - p_lat) * kz;
          x2 := ((t->'gps'->>1)::float8 - p_lng) * kx;    y2 := ((t->'gps'->>0)::float8 - p_lat) * kz;
          dx := x2 - x1; dy := y2 - y1; L2 := dx*dx + dy*dy;
          u := case when L2 > 0 then greatest(0, least(1, -(x1*dx + y1*dy) / L2)) else 0 end;
          d := sqrt((x1 + u*dx)^2 + (y1 + u*dy)^2);
          if d < bd then
            bd := d;
            best := jsonb_build_object(
              'line_id', r.id,
              'line_name', coalesce(r.data->>'kv','') || 'kV ' || regexp_replace(coalesce(r.data->>'name',''), '\s*T/?L\s*$', '') || ' T/L',
              'kv', coalesce(round(nullif(r.data->>'kv','')::numeric)::int, 154),
              'circuits', coalesce(round(nullif(r.data->>'circuits','')::numeric)::int, 2),
              'a', jsonb_build_object('label', prev->>'label', 'lat', (prev->'gps'->>0)::float8, 'lng', (prev->'gps'->>1)::float8, 'h', prev->'h', 'cir', prev->'cir'),
              'b', jsonb_build_object('label', t->>'label',    'lat', (t->'gps'->>0)::float8,    'lng', (t->'gps'->>1)::float8,    'h', t->'h',    'cir', t->'cir'),
              'u', u);
          end if;
        end if;
        prev := t;
      end if;
    end loop;
  end loop;
  if best is null then return jsonb_build_object('near', false); end if;
  return best || jsonb_build_object('dist', round(bd::numeric, 1));
end $$;
revoke all on function public.oemul_nearest(double precision, double precision) from public, anon, authenticated;

-- 기사 앱용: 100m 안일 때만 그 경간 하나를 돌려줌 (밖이면 near=false 만)
create or replace function public.oemul_span(p_lat double precision, p_lng double precision)
returns jsonb language plpgsql stable security definer set search_path = public as $$
declare j jsonb;
begin
  if p_lat is null or p_lng is null or abs(p_lat) > 90 or abs(p_lng) > 180 then return jsonb_build_object('near', false); end if;
  j := public.oemul_nearest(p_lat, p_lng);
  if coalesce((j->>'near')::boolean, true) = false or (j->>'dist')::float8 > 100 then
    return jsonb_build_object('near', false);
  end if;
  return j || jsonb_build_object('near', true);
end $$;
grant execute on function public.oemul_span(double precision, double precision) to anon, authenticated;

-- 기사 앱용: 작업 예정 / 위험 / 작업 끝 알리기 (기기마다 한 줄)
create or replace function public.oemul_report(
  p_token text, p_eq text, p_boom real, p_lat double precision, p_lng double precision, p_acc real,
  p_work text, p_dur text, p_phone text, p_status text, p_clear real)
returns jsonb language plpgsql volatile security definer set search_path = public as $$
declare j jsonb; h text; rid uuid;
begin
  if p_token is null or length(p_token) < 16 then raise exception '기기 표식이 잘못됐어요'; end if;
  if p_status not in ('planned','danger','done') then raise exception '상태 값이 잘못됐어요'; end if;
  h := md5(p_token);
  if p_status = 'done' then
    update public.tower3d_equip set status = 'done', updated_at = now() where token_hash = h returning id into rid;
    return jsonb_build_object('ok', true, 'id', rid);
  end if;
  j := public.oemul_span(p_lat, p_lng);
  if not coalesce((j->>'near')::boolean, false) then raise exception '송전선로 100m 안이 아니에요'; end if;
  insert into public.tower3d_equip as e (token_hash, eq, boom, lat, lng, acc, line_id, line_name, span, dist_h, clear_min, work, dur, phone, status, updated_at)
  values (h, left(coalesce(p_eq,'crane'),20), p_boom, p_lat, p_lng, p_acc, j->>'line_id', j->>'line_name',
          'No.' || (j->'a'->>'label') || '→No.' || (j->'b'->>'label'), (j->>'dist')::real, p_clear,
          left(coalesce(p_work,''),60), left(coalesce(p_dur,''),30), left(regexp_replace(coalesce(p_phone,''),'[^0-9-]','','g'),20), p_status, now())
  on conflict (token_hash) do update set
    eq = excluded.eq, boom = excluded.boom, lat = excluded.lat, lng = excluded.lng, acc = excluded.acc,
    line_id = excluded.line_id, line_name = excluded.line_name, span = excluded.span, dist_h = excluded.dist_h,
    clear_min = excluded.clear_min,
    work = case when excluded.work <> '' then excluded.work else e.work end,
    dur = case when excluded.dur <> '' then excluded.dur else e.dur end,
    phone = case when excluded.phone <> '' then excluded.phone else e.phone end,
    status = excluded.status,
    created_at = case when e.status = 'done' then now() else e.created_at end,
    ack_name = case when e.status = 'done' then '' else e.ack_name end,
    ack_at = case when e.status = 'done' then null else e.ack_at end,
    updated_at = now()
  returning id into rid;
  return jsonb_build_object('ok', true, 'id', rid, 'span', 'No.' || (j->'a'->>'label') || '→No.' || (j->'b'->>'label'), 'line_name', j->>'line_name');
end $$;
grant execute on function public.oemul_report(text, text, real, double precision, double precision, real, text, text, text, text, real) to anon, authenticated;

-- 기사 앱용: 직원이 확인했는지 보기 (내 기기 줄만)
create or replace function public.oemul_mine(p_token text)
returns jsonb language sql stable security definer set search_path = public as $$
  select coalesce((select jsonb_build_object('status', status, 'ack_name', ack_name, 'ack_at', ack_at, 'span', span, 'line_name', line_name)
                     from public.tower3d_equip where token_hash = md5(p_token)), '{}'::jsonb);
$$;
grant execute on function public.oemul_mine(text) to anon, authenticated;

-- 직원 앱용: 확인(출동) 표시
create or replace function public.oemul_ack(p_id uuid, p_name text) returns void
language plpgsql security definer set search_path = public as $$
begin
  if not public.tower3d_is_member() then raise exception '승인된 회원만 할 수 있어요'; end if;
  update public.tower3d_equip set ack_name = coalesce(p_name,''), ack_at = now() where id = p_id;
end $$;
grant execute on function public.oemul_ack(uuid, text) to authenticated;

-- 새 작업 예정이 바로 뜨도록 실시간 알림에 넣기
do $$ begin
  if not exists (select 1 from pg_publication_tables where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'tower3d_equip') then
    execute 'alter publication supabase_realtime add table public.tower3d_equip';
  end if;
exception when undefined_object then null;
end $$;
