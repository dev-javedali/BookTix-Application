import {randomBytes, createHash} from 'node:crypto'
import {writeFileSync, mkdirSync} from 'node:fs'
import {fileURLToPath} from 'node:url'

const directory = fileURLToPath(new URL('../.private/', import.meta.url))
mkdirSync(directory,{recursive:true,mode:0o700})
const invitations = ['superadmin','karachi.admin','lahore.admin','islamabad.admin']
  .map(id => [id+'@booktix.demo',randomBytes(32).toString('base64url')])
const digests = invitations.map(([,token])=>createHash('sha256').update(token).digest('hex'))
writeFileSync(directory+'invitations.json',JSON.stringify({
  activation:Object.fromEntries(invitations),
  BOOKTIX_DEMO_INVITES:digests.join(',')
},null,2), {flag:'wx',mode:0o600})
console.log('Created .private/invitations.json. Treat it as a secret. Only send the digests to the server.')
