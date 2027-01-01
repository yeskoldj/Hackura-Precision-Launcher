// No admin web route. Wrangler uses the operator's own Cloudflare session.
import {execFileSync} from 'node:child_process'
import {gunzipSync} from 'node:zlib'
const [op,id]=process.argv.slice(2)
const file=process.argv[4]
const run=sql=>JSON.parse(execFileSync('npx',['--yes','wrangler@4.177.0','d1','execute','hackura-community','--remote','--json','--command',sql],{encoding:'utf8',maxBuffer:1<<26}))[0]
// People are found by the code their phone shows: the first letters of the digest.
function person(table,column) {
  if (!/^[0-9a-fA-F]{6,64}$/.test(id||'')) throw Error('Give the reporter code (6 letters or more)')
  const found=run("SELECT "+column+" d FROM "+table+" WHERE "+column+" LIKE '"+id.toLowerCase()+"%'").results
  if (found.length!==1) throw Error(found.length+' matches for that code')
  return found[0].d
}
if(op==='summary') console.table(run('SELECT * FROM daily ORDER BY day DESC,mirror DESC LIMIT 100').results)
else if(op==='people') console.table(run(`SELECT upper(substr(i.digest,1,6)) code, coalesce(n.name,'') name, count(r.bucket) reports,
  datetime(max(r.bucket)*300,'unixepoch') last_utc, i.digest IN (SELECT digest FROM blocked) blocked
  FROM invites i LEFT JOIN names n ON n.owner=i.digest LEFT JOIN reports r ON r.owner=i.digest GROUP BY i.digest ORDER BY reports DESC`).results)
else if(op==='logs') console.table(run(`SELECT upper(substr(l.owner,1,6)) code, coalesce(n.name,'') person, l.name file, datetime(l.at,'unixepoch') utc, mirror, length(data) bytes
  FROM logs l LEFT JOIN names n ON n.owner=l.owner ${id?"WHERE l.owner='"+person('invites','digest')+"'":''} ORDER BY l.at DESC LIMIT 100`).results)
else if(op==='log') {
  if(!/^\d{8}-\d{6}-s\d{3,4}$/.test(file||'')) throw Error('Give the file name that logs shows')
  const row=run("SELECT hex(data) h FROM logs WHERE owner='"+person('invites','digest')+"' AND name='"+file+"'").results[0]
  if(!row) throw Error('No such recording')
  process.stdout.write(gunzipSync(Buffer.from(row.h,'hex'),{maxOutputLength:4<<20}))
}
else if(op==='block') console.log('Blocked:',run("INSERT OR IGNORE INTO blocked VALUES('"+person('invites','digest')+"')").meta.changes)
else if(op==='unblock') console.log('Unblocked:',run("DELETE FROM blocked WHERE digest='"+person('blocked','digest')+"'").meta.changes)
else if(op==='revoke') console.log('Person and reports removed:',run("DELETE FROM invites WHERE digest='"+person('invites','digest')+"'").meta.changes)
else throw Error('Use summary, people, logs [code], log <code> <file>, block <code>, unblock <code> or revoke <code> (revoke deletes the reports)')
