// 분양수첩: 통화 녹음 → 글 → 손님 카드용 요약
// 녹음과 글은 저장하지 않고, 요약 결과만 앱(폰)으로 돌려준다.
// Vercel 환경 변수: GROQ_API_KEY (필수), SUMMARY_MODEL (선택)
export const config = { maxDuration: 60 };

const STT_MODEL = 'whisper-large-v3-turbo';
const SUM_MODEL = process.env.SUMMARY_MODEL || 'openai/gpt-oss-20b';
const STEPS = ['통화함', '자료 보냄', '방문 약속', '방문함', '계약', '보류'];

const json = (obj, status = 200) => new Response(JSON.stringify(obj), {
  status, headers: { 'content-type': 'application/json; charset=utf-8', 'cache-control': 'no-store' }
});

export async function POST(request) {
  const key = process.env.GROQ_API_KEY;
  if (!key) return json({ error: 'no_key', message: '서버에 AI 키가 아직 없어요' }, 503);

  const u = new URL(request.url);
  const name = (u.searchParams.get('name') || '').slice(0, 40);
  const site = (u.searchParams.get('site') || '').slice(0, 60);
  const today = (u.searchParams.get('today') || '').slice(0, 10);
  const mime = request.headers.get('content-type') || 'audio/mp4';
  const ext = /mpeg|mp3/.test(mime) ? 'mp3' : /amr/.test(mime) ? 'amr' : /wav/.test(mime) ? 'wav' : /ogg/.test(mime) ? 'ogg' : 'm4a';

  const buf = await request.arrayBuffer();
  if (!buf.byteLength) return json({ error: 'empty' }, 400);

  // 1) 녹음 → 글
  const fd = new FormData();
  fd.append('file', new Blob([buf], { type: mime }), 'call.' + ext);
  fd.append('model', STT_MODEL);
  fd.append('language', 'ko');
  fd.append('response_format', 'json');
  fd.append('prompt', '분양 상담 통화. 평형, 타입, 분양가, 계약금, 중도금, 대출, 모델하우스, 방문 예약.');
  const sttRes = await fetch('https://api.groq.com/openai/v1/audio/transcriptions', {
    method: 'POST', headers: { authorization: 'Bearer ' + key }, body: fd
  });
  if (!sttRes.ok) return json({ error: 'stt', message: '녹음을 글로 바꾸지 못했어요', detail: (await sttRes.text()).slice(0, 300) }, 502);
  const text = ((await sttRes.json()).text || '').trim();
  if (text.length < 15) return json({ ok: true, empty: true, summary: '', fields: {} });

  // 2) 글 → 손님 카드 요약
  const sys = '너는 분양 상담사의 손님 수첩을 정리하는 비서다. 통화 받아쓰기(오타가 있을 수 있음)를 읽고 손님 카드에 넣을 내용만 뽑는다.\n' +
    '규칙: 통화에 나온 것만 적고 지어내지 않는다. 모르면 빈 문자열. 짧고 쉬운 말로.\n' +
    '오늘 날짜: ' + (today || '모름') + '. 날짜는 YYYY-MM-DD, 시간은 HH:MM(24시간)으로. "내일", "토요일" 같은 말은 오늘 기준으로 바꾼다.\n' +
    'step은 통화 내용으로 판단해 다음 중 하나: ' + STEPS.join(', ') + ' (방문 약속을 잡았으면 "방문 약속", 모르면 빈 문자열).\n' +
    'JSON 하나만 답한다: {"summary":"손님이 한 말 중심 2~3문장","want":"관심 평형·타입","budget":"예산·자금 상황","purpose":"실거주/투자 등","worry":"걱정하거나 망설이는 점","visitDate":"","visitTime":"","callDate":"다시 연락하기로 한 날","callTime":"","todo":"상담사가 다음에 할 일 한 줄","step":""}';
  const user = (name ? '손님 이름: ' + name + '\n' : '') + (site ? '현장: ' + site + '\n' : '') + '통화 받아쓰기:\n' + text.slice(0, 12000);
  const sumRes = await fetch('https://api.groq.com/openai/v1/chat/completions', {
    method: 'POST',
    headers: { authorization: 'Bearer ' + key, 'content-type': 'application/json' },
    body: JSON.stringify({
      model: SUM_MODEL, temperature: 0.2,
      response_format: { type: 'json_object' },
      messages: [{ role: 'system', content: sys }, { role: 'user', content: user }]
    })
  });
  if (!sumRes.ok) return json({ error: 'sum', message: '요약하지 못했어요', detail: (await sumRes.text()).slice(0, 300) }, 502);
  let f = {};
  try { f = JSON.parse((await sumRes.json()).choices[0].message.content); } catch (e) { return json({ error: 'parse', message: '요약 결과를 읽지 못했어요' }, 502); }
  const s = (k) => (typeof f[k] === 'string' ? f[k].trim().slice(0, 400) : '');
  const fields = {
    want: s('want'), budget: s('budget'), purpose: s('purpose'), worry: s('worry'),
    visitDate: /^\d{4}-\d{2}-\d{2}$/.test(s('visitDate')) ? s('visitDate') : '',
    visitTime: /^\d{2}:\d{2}$/.test(s('visitTime')) ? s('visitTime') : '',
    callDate: /^\d{4}-\d{2}-\d{2}$/.test(s('callDate')) ? s('callDate') : '',
    callTime: /^\d{2}:\d{2}$/.test(s('callTime')) ? s('callTime') : '',
    todo: s('todo'), step: STEPS.includes(s('step')) ? s('step') : ''
  };
  return json({ ok: true, summary: s('summary'), fields });
}

export function GET() { return json({ ok: true, ready: !!process.env.GROQ_API_KEY }); }
