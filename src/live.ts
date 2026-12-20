import {Env,need,Fault} from './shared';
const uuid=/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
export function readLive(raw:string) {
 need(raw.length<=32_768,400);
 const v=JSON.parse(raw);
 need(v?.type==='live'&&typeof v.to==='string'&&typeof v.key==='string'&&uuid.test(v.to)&&uuid.test(v.key),400);
 switch(v.op){
  case 'invite':
   need(['file','screen'].includes(v.kind)&&['direct','relay'].includes(v.mode),400);
   return {to:String(v.to),data:{type:'live',key:v.key,op:v.op,kind:v.kind,mode:v.mode}};
  case 'accept': case 'end':
   return {to:String(v.to),data:{type:'live',key:v.key,op:v.op}};
  case 'offer': case 'answer':
   need(typeof v.sdp==='string'&&v.sdp.startsWith('v=0')&&v.sdp.length<=31_000,400);
   return {to:String(v.to),data:{type:'live',key:v.key,op:v.op,sdp:v.sdp}};
  default: throw new Fault(400,'不支持的实时协作信令');
 }
}
export const liveRelayReady=(e:Env)=>!!((e.TURN_KEY_ID&&e.TURN_API_TOKEN)||(e.LIVE_TURN_URL&&e.LIVE_TURN_SECRET));
export async function relayServers(e:Env,sid:string){
 const ttl=3600;
 if(e.LIVE_TURN_URL&&e.LIVE_TURN_SECRET){
  need(/^turns?:[^\s/?#]+(?::\d+)?(?:\?transport=(?:udp|tcp))?$/.test(e.LIVE_TURN_URL),503,'中继地址配置无效');
  const username=`${Math.floor(Date.now()/1000)+ttl}:${sid}`;
  const k=await crypto.subtle.importKey('raw',new TextEncoder().encode(e.LIVE_TURN_SECRET),{name:'HMAC',hash:'SHA-1'},false,['sign']);
  const bytes=new Uint8Array(await crypto.subtle.sign('HMAC',k,new TextEncoder().encode(username)));
  return [{urls:e.LIVE_TURN_URL,username,credential:btoa(String.fromCharCode(...bytes))}];
 }
 need(e.TURN_KEY_ID&&/^[\w-]+$/.test(e.TURN_KEY_ID)&&e.TURN_API_TOKEN,503,'尚未配置服务器中继');
 try{
  const r=await fetch(`https://rtc.live.cloudflare.com/v1/turn/keys/${e.TURN_KEY_ID}/credentials/generate-ice-servers`,{method:'POST',headers:{Authorization:`Bearer ${e.TURN_API_TOKEN}`,'Content-Type':'application/json'},body:JSON.stringify({ttl}),signal:AbortSignal.timeout(8000)});
  if(!r.ok)throw new Error();
  const b=await r.json() as {iceServers?:{urls:string|string[],username?:string,credential?:string}[]};
  const servers=(b.iceServers||[]).flatMap(s=>{const urls=(Array.isArray(s.urls)?s.urls:[s.urls]).filter(x=>/^turns?:/.test(x)&&!/:53(?:\?|$)/.test(x));return urls.length&&typeof s.username==='string'&&typeof s.credential==='string'?[{urls,username:s.username,credential:s.credential}]:[]});
  if(servers.length)return servers;
 }catch{/* Never log provider response or credentials. */}
 throw new Fault(502,'未能获取中继凭证');
}
