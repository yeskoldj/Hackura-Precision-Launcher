// No admin web route. Wrangler uses the operator's own Cloudflare session.
import {execFileSync} from 'node:child_process'
const [op,id]=process.argv.slice(2)
const run=sql=>JSON.parse(execFileSync('npx',['--yes','wrangler@4.177.0','d1','execute','hackura-community','--remote','--json','--command',sql],{encoding:'utf8'}))[0]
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
else if(op==='block') console.log('Blocked:',run("INSERT OR IGNORE INTO blocked VALUES('"+person('invites','digest')+"')").meta.changes)
else if(op==='unblock') console.log('Unblocked:',run("DELETE FROM blocked WHERE digest='"+person('blocked','digest')+"'").meta.changes)
else if(op==='revoke') console.log('Person and reports removed:',run("DELETE FROM invites WHERE digest='"+person('invites','digest')+"'").meta.changes)
else throw Error('Use summary, people, block <code>, unblock <code> or revoke <code> (revoke deletes the reports)')
