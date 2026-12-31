import {DatabaseSync} from 'node:sqlite'
import {readFileSync} from 'node:fs'
import assert from 'node:assert/strict'
import worker,{digest} from './worker.mjs'
const db = new DatabaseSync(':memory:')
db.exec('PRAGMA foreign_keys=ON;'+readFileSync(new URL('schema.sql',import.meta.url),'utf8'))
const env={LIMIT:{limit:async()=>({success:true})}, DB:{
  prepare(sql){const stmt=db.prepare(sql);return {run:()=>stmt.run(),bind(...a){return {
    run:()=>({meta:stmt.run(...a)}),first:()=>stmt.get(...a)}}}},
  batch:async ops=>ops.forEach(o=>o.run())
}}
const t='1'.repeat(64)
const report={v:1,mirror:55,cpu:49,available:1900,total:3200,heap:100,crash:0,freeze:1,stall:2,audio:0,pressure:0,loops:1,starts:3,ends:2,usb:1,timeout:0,drops:1,retrans:0}
async function send(status,data=report,key=t,method='POST',path='report'){
 const body=method==='POST'?JSON.stringify(data):undefined
 const req=new Request('https://unit.test/v1/'+path,{method,body,headers:{
   Authorization:'Bearer '+key,'Content-Length':String(body?.length||0),'Content-Type':'application/json'}})
 const res=await worker.fetch(req,env)
 assert.equal(res.status,status)
 assert.equal(await res.text(),'')
}
await send(401,report,'')
await send(403,report,'0'.repeat(64))
await send(405,null,t,'GET')
await send(404,null,t,'POST','other')
await send(404,null,t,'POST','check')
await send(405,null,t,'DELETE','join')
await send(403)
await send(204,null,t,'POST','join')
db.exec('UPDATE invites SET expires=unixepoch()+60')
await send(204,null,t,'POST','join')
assert.equal(db.prepare('SELECT count(*) n FROM invites WHERE expires>unixepoch()+7775000').get().n,1)
await send(400,{...report,notes:'never store'})
await send(400,{...report,cpu:101})
await send(400,{...report,cpu:'1'})
await send(413,'x'.repeat(2048))
await send(204)
await send(409)
assert.equal(db.prepare('SELECT reconnect_loops FROM daily').get().reconnect_loops,1)
db.exec('UPDATE reports SET bucket=0')
await worker.scheduled(null,env)
assert.equal(db.prepare('SELECT count(*) n FROM reports').get().n,0)
await send(204)
await send(204,null,t,'DELETE')
assert.equal(db.prepare('SELECT count(*) n FROM reports').get().n,0)
await send(403)
await send(204,null,t,'POST','join')
db.exec("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i+1 FROM n WHERE i<199) INSERT INTO invites SELECT 'x'||i,unixepoch()+7776000 FROM n")
await send(429,null,'2'.repeat(64),'POST','join')
await send(204,null,t,'POST','join')
db.exec("INSERT INTO reports SELECT digest,unixepoch()/300,'{}' FROM invites WHERE digest LIKE 'x%' LIMIT 100")
await send(409)
env.LIMIT.limit=async()=>({success:false})
await send(429)
console.log('PASS: open joining and its caps, schema, size, deduplication, privacy, expiry, deletion and throttling')
