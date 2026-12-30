// No admin web route. Wrangler uses the operator's own Cloudflare session.
import {execFileSync} from 'node:child_process'
const [op,id]=process.argv.slice(2)
let sql
if(op==='summary') sql='SELECT * FROM daily ORDER BY day DESC,mirror DESC LIMIT 100'
else if(op==='revoke' && /^[0-9a-f]{64}$/.test(id||'')) sql="DELETE FROM invites WHERE digest='"+id+"'"
else throw Error('Use summary or revoke <invitation digest>')
const result=JSON.parse(execFileSync('npx',['--yes','wrangler@4.177.0','d1','execute','hackura-community','--remote','--json','--command',sql],{encoding:'utf8'}))
if(op==='summary') console.table(result[0].results)
else console.log('Invitations removed:',result[0].meta.changes)
