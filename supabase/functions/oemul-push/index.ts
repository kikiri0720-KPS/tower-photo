// 외물접촉 푸시 알림 — Supabase Edge Function "oemul-push" (v21.103)
// Supabase › Edge Functions › Deploy a new function › Via Editor → 이름 oemul-push, 이 파일 전부 붙여넣기 → Deploy
// 설정: 함수의 "Verify JWT" 끄기 · Secrets 에 FCM_SERVICE_ACCOUNT (Firebase 서비스 계정 JSON 전체) 넣기
//
// 트리거가 {id}만 보냄 → 여기서 서버 표를 직접 다시 읽어 확인하므로, 누가 이 주소를 불러도
// 실제로 있는 새 신고만, 그것도 한 번만 보내짐.
import { createClient } from "jsr:@supabase/supabase-js@2";

const sb = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!);
const EQN: Record<string, string> = { crane: "크레인", cargo: "카고크레인", pump: "펌프카", lift: "고소작업차", ladder: "사다리차", auger: "오거크레인", dump: "덤프트럭", exc: "굴착기", longexc: "롱붐 굴착기", angle: "앵글크레인", pile: "항타기", unknown: "미확인 장비" };

const b64u = (b: ArrayBuffer | Uint8Array | string) => {
  const u = typeof b === "string" ? new TextEncoder().encode(b) : new Uint8Array(b as ArrayBuffer);
  let s = ""; u.forEach((c) => (s += String.fromCharCode(c)));
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
};

let TOK: { v: string; exp: number } | null = null;
async function googleToken(sa: any): Promise<string> {
  if (TOK && TOK.exp > Date.now() + 60e3) return TOK.v;
  const now = Math.floor(Date.now() / 1000);
  const head = b64u(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const body = b64u(JSON.stringify({
    iss: sa.client_email, scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token", iat: now, exp: now + 3600,
  }));
  const pem = String(sa.private_key).replace(/-----[^-]+-----/g, "").replace(/\s+/g, "");
  const der = Uint8Array.from(atob(pem), (c) => c.charCodeAt(0));
  const key = await crypto.subtle.importKey("pkcs8", der, { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" }, false, ["sign"]);
  const sig = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, new TextEncoder().encode(head + "." + body));
  const jwt = head + "." + body + "." + b64u(sig);
  const r = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST", headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: "grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=" + jwt,
  });
  const j = await r.json();
  if (!j.access_token) throw new Error("구글 인증 실패: " + JSON.stringify(j));
  TOK = { v: j.access_token, exp: Date.now() + (j.expires_in || 3600) * 1000 };
  return TOK.v;
}

const res = (s: string, status = 200) => new Response(s, { status });

Deno.serve(async (req) => {
  try {
    const { id } = await req.json().catch(() => ({}));
    if (!id) return res("no id", 400);
    const { data: r } = await sb.from("tower3d_equip").select("*").eq("id", id).maybeSingle();
    if (!r || !["planned", "danger"].includes(r.status)) return res("skip: status");
    if (Date.now() - new Date(r.updated_at).getTime() > 10 * 60e3) return res("skip: old");
    const key = r.status + "|" + r.created_at;
    if (r.push_key === key) return res("skip: sent");
    const { data: claim } = await sb.from("tower3d_equip").update({ push_key: key }).eq("id", id).neq("push_key", key).select("id");
    if (!claim || !claim.length) return res("skip: sent");

    // 받는 사람: 승인된 회원의 폰 전부
    const { data: mem } = await sb.from("tower3d_members").select("user_id").eq("approved", true);
    const ok = new Set((mem || []).map((m: any) => m.user_id));
    const { data: toks } = await sb.from("tower3d_push").select("token,user_id");
    const list = (toks || []).filter((t: any) => ok.has(t.user_id));
    if (!list.length) return res("no receivers");

    const sa = JSON.parse(Deno.env.get("FCM_SERVICE_ACCOUNT") || "{}");
    if (!sa.client_email) return res("FCM_SERVICE_ACCOUNT 비밀값이 없어요", 500);
    const at = await googleToken(sa);
    const dng = r.status === "danger";
    const n = EQN[r.eq] || "중장비";
    const title = (dng ? "⚠ 중장비 붐 전선 접근 · " : "🏗 중장비 작업 예정 · ") + (r.line_name || "");
    const body = `${n}${r.boom ? " 붐 " + r.boom + "m" : ""} · ${r.span || ""} · 선로에서 ${Math.round(r.dist_h || 0)}m 떨어져 ${dng ? "붐 접근 위험" : "작업 예정"}${r.work ? " · " + r.work : ""}`;

    let sent = 0, gone = 0;
    await Promise.all(list.map(async (t: any) => {
      const f = await fetch(`https://fcm.googleapis.com/v1/projects/${sa.project_id}/messages:send`, {
        method: "POST", headers: { Authorization: "Bearer " + at, "Content-Type": "application/json" },
        body: JSON.stringify({ message: {
          token: t.token,
          notification: { title, body },
          data: { eqid: String(r.id), status: r.status },
          android: { priority: "HIGH", notification: { channel_id: "oemul", sound: "default", default_vibrate_timings: true } },
        } }),
      });
      if (f.ok) { sent++; return; }
      const e = await f.text();
      if (f.status === 404 || /UNREGISTERED|INVALID_ARGUMENT.*token/i.test(e)) { gone++; await sb.from("tower3d_push").delete().eq("token", t.token); }
      else console.error("FCM", f.status, e);
    }));
    return res(`sent ${sent}, removed ${gone}`);
  } catch (e) {
    console.error(e);
    return res(String(e), 500);
  }
});
