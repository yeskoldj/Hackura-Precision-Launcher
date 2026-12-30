// Operator only. The opaque invitation never appears in a shell argument or a database.
import {execFileSync} from 'node:child_process'
import {randomBytes} from 'node:crypto'
import {openSync,closeSync,writeFileSync,unlinkSync} from 'node:fs'
import {isAbsolute} from 'node:path'
import {digest} from './worker.mjs'
const file=process.argv[2]
if (!file || !isAbsolute(file) || file.startsWith(process.cwd()+'/')) {
  throw Error('Give a new absolute private output path outside the project.')
}
const token=randomBytes(32).toString('hex')
const hash=await digest(token)
const fd=openSync(file,'wx',0o600)
try {
  writeFileSync(fd,token+'\n')
  const sql="INSERT INTO invites VALUES ('"+hash+"',unixepoch()+7776000)"
  execFileSync('npx',['--yes','wrangler@4.177.0','d1','execute','hackura-community','--remote','--command',sql],{stdio:'pipe'})
  console.log('Invitation saved privately. Valid for 90 days. Revocation digest:',hash)
} catch (error) {
  unlinkSync(file)
  throw error
} finally {closeSync(fd)}
