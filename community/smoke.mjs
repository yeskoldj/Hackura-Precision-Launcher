// Operator-only synthetic end-to-end smoke. No participant data.
import {execFileSync} from 'node:child_process'
import {randomBytes} from 'node:crypto'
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
await check('check','POST',403)
db("INSERT INTO invites VALUES ('"+id+"',unixepoch()+300)")
try {
 await check('check','POST',204)
 const report={v:1,mirror:55,cpu:4,available:128,total:256,heap:20,crash:0,freeze:0,stall:0,audio:0,pressure:0,loops:0,starts:1,ends:0,usb:0,timeout:0,drops:0,retrans:0}
 await check('report','POST',400,{...report,extra:'fixture'})
 await check('report','POST',204,report)
 assert.equal(db("SELECT count(*) AS n FROM reports WHERE owner='"+id+"'")[0].n,1)
 await check('report','DELETE',204)
 await check('check','POST',403)
 assert.equal(db("SELECT count(*) AS n FROM reports WHERE owner='"+id+"'")[0].n,0)
 console.log('PASS: synthetic record saved and deleted. Test invitation revoked.')
} finally {db("DELETE FROM invites WHERE digest='"+id+"'")}
