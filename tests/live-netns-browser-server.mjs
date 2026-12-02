import {chromium} from 'playwright';
import {mkdtemp,rm} from 'node:fs/promises';
import {tmpdir} from 'node:os';import {join} from 'node:path';import net from 'node:net';
// Persistent (non-incognito) profile: OPFS must not inherit the incognito in-memory quota.
const profile=await mkdtemp(join(tmpdir(),'ql-netns-profile-'));
const context=await chromium.launchPersistentContext(profile,{headless:true,ignoreHTTPSErrors:true,args:['--no-sandbox','--disable-dev-shm-usage','--no-proxy-server','--disable-gpu','--remote-debugging-port=9230']});
const sockets=new Set();
const proxy=net.createServer(client=>{const target=net.connect(9230,'127.0.0.1');for(const socket of [client,target]){sockets.add(socket);socket.on('close',()=>sockets.delete(socket))}client.pipe(target);target.pipe(client);target.on('error',()=>client.destroy());client.on('error',()=>target.destroy());});
await new Promise(r=>proxy.listen(9231,'0.0.0.0',r));
console.log('BROWSER_ENDPOINT http://0.0.0.0:9231');
let closing=false;
async function shutdown(){if(closing)return;closing=true;console.log('BROWSER_SHUTDOWN_START');
 const closed=new Promise(r=>proxy.close(r));for(const socket of sockets)socket.destroy();
 try{await context.close();await closed;await rm(profile,{recursive:true,force:true});console.log('BROWSER_SHUTDOWN_COMPLETE profileRemoved=true')}catch(e){console.error(e);process.exitCode=1}
}
process.on('SIGTERM',shutdown);process.on('SIGINT',shutdown);
