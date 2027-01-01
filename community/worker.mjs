// Store only a freshly constructed map of bounded integers. Never store the request body.
const fields = {v:1,mirror:9999,cpu:100,available:32768,total:32768,heap:32768,
  crash:65535,freeze:65535,stall:65535,audio:65535,pressure:65535,loops:65535,
  starts:65535,ends:65535,usb:65535,timeout:65535,drops:65535,retrans:65535}
// Version 2, only from people who accepted it: how long each part was in use. Still numbers only.
const detail = {samples:65535,cpuavg:100,own:100,aa:65535,wifi:65535,video:65535,split:65535,map:65535,fps:60,late:65535,
  model:2,link:3,net:3,bt:1}
export function normalize(obj) {
  if (!obj || Array.isArray(obj) || typeof obj !== 'object') return null
  const wanted = obj.v === 2 ? {...fields,...detail,v:2} : fields
  if (Object.keys(obj).length !== Object.keys(wanted).length) return null
  const clean = {}
  for (const [key,max] of Object.entries(wanted)) {
    const n = obj[key]
    if (!Number.isSafeInteger(n) || n < 0 || n > max) return null
    clean[key] = n
  }
  if (clean.v === 2 && (!clean.samples || ![30,60].includes(clean.fps) ||
      ['aa','wifi','video','split','map'].some(k => clean[k] > clean.samples))) return null
  return clean.v >= 1 && clean.mirror > 0 && clean.total > 0 &&
    clean.available <= clean.total && clean.heap <= clean.total ? clean : null
}
/** First name or nickname: no email, phone number or link fits. */
export function cleanName(obj) {
  if (!obj || typeof obj !== 'object' || Object.keys(obj).length !== 1 || typeof obj.name !== 'string') return null
  const name = obj.name.normalize('NFC').trim()
  return name.length <= 18 && /^[\p{L}\p{N}][\p{L}\p{M}\p{N} .'’-]*$/u.test(name) &&
    (name.match(/\p{N}/gu) || []).length < 5 && !/\.\p{L}/u.test(name) ? name : null
}
const reply = status => new Response(null,{status,headers:{'Cache-Control':'no-store'}})
export async function digest(token) {
  const bytes = await crypto.subtle.digest('SHA-256',new TextEncoder().encode(token))
  return Array.from(new Uint8Array(bytes),b=>b.toString(16).padStart(2,'0')).join('')
}
async function handle(req,env) {
  const url = new URL(req.url)
  if (url.protocol !== 'https:' || !['/v1/report','/v1/join','/v1/name'].includes(url.pathname) || url.search) return reply(404)
  if (!['POST','DELETE'].includes(req.method)) return reply(405)
  if (!(await env.LIMIT.limit({key:req.headers.get('CF-Connecting-IP') || 'unknown'})).success) return reply(429)
  const token = /^Bearer ([a-f0-9]{64})$/.exec(req.headers.get('Authorization') || '')
  if (!token) return reply(401)
  const owner = await digest(token[1])
  if (url.pathname === '/v1/join') {
    if (req.method !== 'POST') return reply(405)
    if (await env.DB.prepare('SELECT 1 FROM blocked WHERE digest=?').bind(owner).first()) return reply(403)
    // Open to everyone. The caps keep a flood of made-up phones inside the free plan.
    const joined = await env.DB.prepare(`INSERT INTO invites SELECT ?1,unixepoch()+7776000
      WHERE EXISTS(SELECT 1 FROM invites WHERE digest=?1)
        OR ((SELECT count(*) FROM invites)<1000 AND (SELECT count(*) FROM invites WHERE expires>unixepoch()+7689600)<200)
      ON CONFLICT(digest) DO UPDATE SET expires=excluded.expires`).bind(owner).run()
    return reply(joined.meta.changes ? 204 : 429)
  }
  if (req.method === 'DELETE') {
    if (url.pathname === '/v1/name') {
      await env.DB.prepare('DELETE FROM names WHERE owner=?').bind(owner).run()
      return reply(204)
    }
    await env.DB.prepare('DELETE FROM invites WHERE digest=?').bind(owner).run()
    return reply(204)
  }
  if (req.headers.get('Content-Type') !== 'application/json' || req.headers.has('Content-Encoding')) return reply(415)
  const size = Number(req.headers.get('Content-Length'))
  if (!(size > 0 && size <= 1024) || !req.body) return reply(413)
  const reader = req.body.getReader()
  const bytes = new Uint8Array(size)
  let pos = 0
  for (;;) {
    const {done,value} = await reader.read()
    if (done) break
    if (pos+value.length>size) {await reader.cancel(); return reply(413)}
    bytes.set(value,pos)
    pos += value.length
  }
  if (pos !== size) return reply(400)
  let data
  try { data=JSON.parse(new TextDecoder().decode(bytes)) } catch {return reply(400)}
  if (url.pathname === '/v1/name') {
    const name = cleanName(data)
    if (!name) return reply(400)
    const saved = await env.DB.prepare(`INSERT INTO names SELECT digest,?2 FROM invites WHERE digest=?1 AND expires>unixepoch()
      AND NOT EXISTS(SELECT 1 FROM blocked WHERE digest=?1)
      ON CONFLICT(owner) DO UPDATE SET name=excluded.name`).bind(owner,name).run()
    return reply(saved.meta.changes ? 204 : 403)
  }
  data = normalize(data)
  if (!data) return reply(400)
  // Single conditional write. A retry within the same five-minute slot cannot inflate counts.
  const result = await env.DB.prepare(`INSERT INTO reports(owner,bucket,payload)
    SELECT digest,unixepoch()/300,? FROM invites WHERE digest=? AND expires>unixepoch()
      AND digest NOT IN (SELECT digest FROM blocked)
      AND (SELECT count(*) FROM (SELECT 1 FROM reports WHERE bucket=unixepoch()/300 LIMIT 100))<100
    ON CONFLICT(owner,bucket) DO NOTHING`).bind(JSON.stringify(data),owner).run()
  if (result.meta.changes) return reply(204)
  const active = await env.DB.prepare('SELECT 1 FROM invites WHERE digest=? AND expires>unixepoch() AND digest NOT IN (SELECT digest FROM blocked)').bind(owner).first()
  return reply(active ? 409 : 403)
}
export default {
  async fetch(req,env) {try {return await handle(req,env)} catch {return reply(503)}},
  async scheduled(event,env) {
    await env.DB.batch([env.DB.prepare('DELETE FROM reports WHERE bucket <= unixepoch()/300-8640'),
      env.DB.prepare('DELETE FROM invites WHERE expires<=unixepoch()')])
  }
}
