// Operator-only synthetic end-to-end smoke. No participant data.
import {execFileSync} from 'node:child_process'
import {randomBytes} from 'node:crypto'
import {gzipSync} from 'node:zlib'
import {digest} from './worker.mjs'
import assert from 'node:assert/strict'
const base='https://hackura-community.yeskoldj.workers.dev/v1/'
const token=randomBytes(32).toString('hex')
const id=await digest(token)
function db(command){
 return JSON.parse(execFileSync('npx',['--yes','wrangler@4.177.0','d1','execute','hackura-community','--remote','--json','--command',command],{encoding:'utf8'}))[0].results
}
async function check(path,method,expected,body) {
 const response=await fetch(base+path,{method,redirect:'error',headers:{Authorization:'Bearer '+token,'Content-Type':'application/json'},body:body?JSON.stringify(body):undefined,signal:AbortSignal.timeout(12000)})
 console.log(path,method,response.status)
 assert.equal(response.status,expected)
}
const report={v:1,mirror:55,cpu:4,available:128,total:256,heap:20,crash:0,freeze:0,stall:0,audio:0,pressure:0,loops:0,starts:1,ends:0,usb:0,timeout:0,drops:0,retrans:0}
await check('report','POST',403,report)
try {
 await check('join','POST',204,{})
 await check('report','POST',400,{...report,extra:'fixture'})
 await check('report','POST',204,report)
 assert.equal(db("SELECT count(*) AS n FROM reports WHERE owner='"+id+"'")[0].n,1)
 await check('name','POST',204,{name:'Smoke'})
 await check('name','POST',400,{name:'a@b.co'})
 db("UPDATE reports SET bucket=bucket-1 WHERE owner='"+id+"'")
 await check('report','POST',204,{...report,v:2,samples:6,cpuavg:4,own:1,aa:6,wifi:0,video:0,split:0,map:0,fps:60,late:0,model:1,link:1,net:2,bt:1})
 const gz=gzipSync('# mirror1 synthetic')
 const put=await fetch(base+'log',{method:'POST',redirect:'error',body:gz,headers:{Authorization:'Bearer '+token,'Content-Type':'application/gzip','X-Hackura-File':'20270101-000000-s001','X-Hackura-Mirror':'1'}})
 console.log('log POST',put.status); assert.equal(put.status,204)
 assert.equal(db("SELECT hex(data) h FROM logs WHERE owner='"+id+"'")[0].h,gz.toString('hex').toUpperCase())
 await check('report','DELETE',204)
 assert.equal(db("SELECT count(*) AS n FROM logs WHERE owner='"+id+"'")[0].n,0)
 await check('report','POST',403,report)
 assert.equal(db("SELECT count(*) AS n FROM reports WHERE owner='"+id+"'")[0].n,0)
 console.log('PASS: synthetic record saved and deleted. Test ID removed.')
} finally {db("DELETE FROM invites WHERE digest='"+id+"'")}
