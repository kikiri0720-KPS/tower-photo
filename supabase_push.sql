-- 외물접촉 푸시 알림 (앱이 꺼져 있어도 직원 폰에 알림) v21.103
-- Supabase › SQL Editor 에 전부 붙여넣고 Run 한 번. 여러 번 실행해도 괜찮아요.
-- 먼저 supabase_auth.sql, supabase_oemul.sql 이 실행돼 있어야 해요.
--
-- · 3D 기별관리 앱(APK)이 켜질 때 그 폰의 알림 주소(FCM 토큰)를 tower3d_push 표에 남김 (승인된 회원만)
-- · 기사가 [작업 예정]을 보내면 tower3d_equip 에 한 줄 → 아래 트리거가 Edge Function(oemul-push)을 부름
-- · oemul-push 가 승인된 회원 폰 전부에 Firebase 푸시를 보냄 (같은 신고는 한 번만)

create extension if not exists pg_net;

create table if not exists public.tower3d_push (
  token      text primary key,
  user_id    uuid not null,
  name       text not null default '',
  updated_at timestamptz not null default now()
);
alter table public.tower3d_push enable row level security;
revoke all on public.tower3d_push from anon, authenticated;   -- 표는 직접 못 읽음 (함수로만 저장·삭제)

create or replace function public.tower3d_push_save(p_token text, p_name text)
returns void language plpgsql volatile security definer set search_path = public as $$
begin
  if auth.uid() is null or not public.tower3d_is_member() then raise exception '승인된 회원만 알림을 받을 수 있어요'; end if;
  if p_token is null or length(p_token) < 20 then raise exception '알림 주소가 잘못됐어요'; end if;
  insert into public.tower3d_push (token, user_id, name, updated_at)
  values (p_token, auth.uid(), left(coalesce(p_name,''), 40), now())
  on conflict (token) do update set user_id = excluded.user_id, name = excluded.name, updated_at = now();
end $$;
revoke all on function public.tower3d_push_save(text, text) from public, anon;
grant execute on function public.tower3d_push_save(text, text) to authenticated;

-- 로그아웃한 폰은 알림 끊기 (토큰을 아는 그 폰만 지울 수 있음)
create or replace function public.tower3d_push_drop(p_token text)
returns void language sql volatile security definer set search_path = public as $$
  delete from public.tower3d_push where token = p_token;
$$;
revoke all on function public.tower3d_push_drop(text) from public;
grant execute on function public.tower3d_push_drop(text) to anon, authenticated;

-- 같은 신고를 두 번 보내지 않게 표시
alter table public.tower3d_equip add column if not exists push_key text not null default '';

-- 새 신고(작업 예정)·위험이 되면 Edge Function 호출
-- v21.133: 기사가 [작업 예정]을 안 누른 '정차 감지'는 알림을 보내지 않음. 정차 감지였다가 [작업 예정]을 누르면 그때 보냄
create or replace function public.oemul_push_fire()
returns trigger language plpgsql security definer set search_path = public as $$
declare noplan text := '^정차 (10분 자동 )?감지';
begin
  if (new.status = 'danger' or (new.status = 'planned' and new.work !~ noplan))
     and (tg_op = 'INSERT' or old.status is distinct from new.status or old.created_at is distinct from new.created_at
          or old.work ~ noplan) then
    perform net.http_post(
      url     := 'https://cyctshvdqhgdglkdehba.supabase.co/functions/v1/oemul-push',
      body    := jsonb_build_object('id', new.id),
      headers := '{"Content-Type":"application/json"}'::jsonb);
  end if;
  return new;
end $$;
drop trigger if exists oemul_push on public.tower3d_equip;
create trigger oemul_push after insert or update on public.tower3d_equip
  for each row execute function public.oemul_push_fire();
