// 한바퀴(엽서 앱) 시험판: 엽서·코멘트를 보내기 전에 AI가 확인한다.
// 글은 저장하지 않고, 괜찮은지만 돌려준다. Vercel 환경 변수 GROQ_API_KEY 사용.
export const config = { maxDuration: 20 };

const MODEL = process.env.CHECK_MODEL || 'openai/gpt-oss-20b';
const json = (obj, status = 200) => new Response(JSON.stringify(obj), {
  status, headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' }
});

// AI가 안 될 때도 막아야 하는 것: 연락처·링크
const CONTACT = /(01[016-9][-\s.]?\d{3,4}[-\s.]?\d{4})|(https?:\/\/)|(www\.)|(\b[\w.-]+@[\w-]+\.[a-z]{2,})|(카톡\s*아이디|카카오\s*아이디|인스타\s*아이디|오픈\s*채팅|오픈채팅|텔레그램|@[a-z0-9_.]{3,})/i;

export async function POST(request) {
  let text = '', kind = 'comment';
  try { const b = await request.json(); text = String(b.text || '').slice(0, 400); kind = b.kind === 'postcard' ? 'postcard' : 'comment'; } catch (e) { return json({ error: 'bad_request' }, 400); }
  if (!text.trim()) return json({ ok: false, reason: '내용을 적어 주세요' });
  if (CONTACT.test(text)) return json({ ok: false, reason: '연락처, 아이디, 링크는 적을 수 없어요' });

  const key = process.env.GROQ_API_KEY;
  if (!key) return json({ ok: true, unchecked: true });

  const sys = '너는 낯선 사람끼리 익명 엽서를 돌려 쓰는 앱의 안전 검사기다. 글 하나를 보고 JSON 하나만 답한다.\n' +
    'ok=false 로 막는 것: 욕설·비하·혐오, 성적인 말, 괴롭힘이나 협박, 만나자거나 연락하자는 말, 광고·홍보, 남의 개인정보.\n' +
    '막지 않는 것: 슬픔·고민·힘든 이야기, 가벼운 농담, 질문.\n' +
    'crisis=true: 스스로 목숨을 끊거나 자해하겠다는 뜻이 보일 때 (ok 와 따로 판단).\n' +
    '{"ok":true,"crisis":false,"reason":"막을 때만, 쓴 사람에게 보여줄 짧고 부드러운 한국어 한 문장"}';
  try {
    const r = await fetch('https://api.groq.com/openai/v1/chat/completions', {
      method: 'POST',
      headers: { authorization: 'Bearer ' + key, 'content-type': 'application/json' },
      body: JSON.stringify({
        model: MODEL, temperature: 0, response_format: { type: 'json_object' },
        messages: [{ role: 'system', content: sys }, { role: 'user', content: (kind === 'postcard' ? '[엽서 본문]\n' : '[코멘트]\n') + text }]
      })
    });
    if (!r.ok) return json({ ok: true, unchecked: true });
    const v = JSON.parse((await r.json()).choices[0].message.content);
    return json({ ok: v.ok !== false, crisis: v.crisis === true, reason: typeof v.reason === 'string' ? v.reason.slice(0, 120) : '' });
  } catch (e) {
    return json({ ok: true, unchecked: true });
  }
}
