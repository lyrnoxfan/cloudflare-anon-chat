export interface Env { DB:D1Database; MEDIA:R2Bucket; ROOMS:DurableObjectNamespace; GUARD:DurableObjectNamespace; ASSETS:Fetcher; APP_SECRET:string; DEV_LOCAL?:string; R2_ACCOUNT_ID?:string; R2_ACCESS_KEY_ID?:string; R2_SECRET_ACCESS_KEY?:string; R2_BUCKET:string; SFU_APP_ID?:string; SFU_APP_SECRET?:string; SFU_DIAGNOSTICS?:string; TURN_KEY_ID?:string; TURN_API_TOKEN?:string; LIVE_TURN_URL?:string; LIVE_TURN_SECRET?:string; LIVE_RELAY_ENABLED?:string }
export interface Session { id:string; nickname:string; expires:number; user_id?:string|null }
export const LIMITS={text:4000,nickname:32,roomName:80,passwordMin:1,passwordMax:128,image:10*1024**2,audio:10*1024**2,video:100*1024**2,file:50*1024**2,members:8,sessionMs:7*86400000,grantMs:2*3600000,uploadMs:120000,callLeaseMs:45000};
export class Fault extends Error { constructor(public status:number,message:string,public details?:Record<string,unknown>){super(message)} }
export function need(value:unknown,status=400,message='请求参数不正确'):asserts value {if(!value)throw new Fault(status,message)}
export const id=()=>crypto.randomUUID();
export const now=()=>Date.now();
export function text(v:unknown,max:number,min=1){need(typeof v==='string'&&v.trim().length>=min&&v.length<=max);return (v as string).trim()}
// 昵称规范化：NFKC 折叠全角/兼容字符，去掉零宽字符与软连字符。
// 昵称可重复且不能证明身份；权限由已认证会话及房间授权决定。
export function normalizeUsername(raw:string):string{return raw.trim().toLowerCase()}
export function friendCode(roomId:string,name:string,password:string){
  const raw=JSON.stringify({v:1,r:roomId,n:name,p:password});
  const bytes=new TextEncoder().encode(raw);let bin='';for(const b of bytes)bin+=String.fromCharCode(b);
  return 'QLF1.'+btoa(bin).replace(/\+/g,'-').replace(/\//g,'_').replace(/=+$/,'')
}
export function normalizeNickname(raw:string):string{
  return raw.normalize('NFKC').replace(/[\u200B-\u200D\uFEFF\u00AD]/g,'').trim();
}
export function cid(v:unknown){return text(v,80)}
export const json=(v:unknown,status=200,headers:HeadersInit={})=>Response.json(v,{status,headers:{'Cache-Control':'no-store',...headers}});
export async function body(req:Request){need(Number(req.headers.get('content-length')||0)<=65536,413,'请求过大');const reader=req.body?.getReader();need(reader,400,'请求正文缺失');const chunks:Uint8Array[]=[];let length=0;for(;;){const {done,value}=await reader.read();if(done)break;length+=value.length;if(length>65536){await reader.cancel();throw new Fault(413,'请求过大')}chunks.push(value)}const bytes=new Uint8Array(length);let at=0;for(const c of chunks){bytes.set(c,at);at+=c.length}try{const value=JSON.parse(new TextDecoder().decode(bytes));need(value&&typeof value==='object'&&!Array.isArray(value),400);return value}catch{throw new Fault(400,'JSON 格式不正确')}}
export const hex=(b:ArrayBuffer)=>Array.from(new Uint8Array(b),x=>x.toString(16).padStart(2,'0')).join('');
export async function sha(s:string){return hex(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(s)))}
export async function password(s:string,salt:string,iterations=100000){const k=await crypto.subtle.importKey('raw',new TextEncoder().encode(s),'PBKDF2',false,['deriveBits']);return hex(await crypto.subtle.deriveBits({name:'PBKDF2',hash:'SHA-256',salt:new TextEncoder().encode(salt),iterations},k,256))}
export function equal(a:string,b:string){if(a.length!==b.length)return false;let d=0;for(let i=0;i<a.length;i++)d|=a.charCodeAt(i)^b.charCodeAt(i);return d===0}
export async function signed(env:Env,s:string){need(env.APP_SECRET?.length>=32,503,'服务端尚未配置安全密钥');const k=await crypto.subtle.importKey('raw',new TextEncoder().encode(env.APP_SECRET),{name:'HMAC',hash:'SHA-256'},false,['sign']);return hex(await crypto.subtle.sign('HMAC',k,new TextEncoder().encode(s)))}
export async function capability(env:Env,scope:string,expires=now()+120000){return `${expires}.${await signed(env,scope+':'+expires)}`}
export async function verifyCap(env:Env,token:string|null,scope:string){need(token,403,'授权缺失');const [exp,sig]=token.split('.');need(Number(exp)>now()&&Number(exp)<now()+3600001&&equal(await signed(env,scope+':'+exp),sig||''),403,'授权已过期')}
export async function session(req:Request,env:Env){const token=req.headers.get('cookie')?.match(/(?:^|;\s*)chat=([^;]+)/)?.[1];need(token,401,'请先输入昵称');const s=await env.DB.prepare('SELECT id,nickname,expires,user_id FROM anonymous_sessions WHERE token_hash=? AND expires>?').bind(await sha(token),now()).first<Session>();need(s,401,'会话已过期，请重新输入昵称');return s}
export async function roomAuth(env:Env,room:string,s:Session){
  // Read the grant and room in one snapshot. A missing grant is distinct from a missing room.
  const r=await env.DB.prepare(`SELECT r.id,r.name,r.kind,g.expires AS grantExpires
    FROM rooms r LEFT JOIN room_sessions g ON r.kind='private' AND g.room_id=r.id AND g.session_id=?
    WHERE r.id=? AND r.status='active'`).bind(s.id,room)
    .first<{id:string;name:string;kind:string;grantExpires:number|null}>();
  need(r,404,'房间不存在');
  if(r.kind==='private')need(r.grantExpires && r.grantExpires>now(),403,'私人房间授权已过期，请重新输入口令');
  return r
}
export async function rate(env:Env,key:string,max:number,ms=60000,cost=1){const stub=env.GUARD.get(env.GUARD.idFromName(key));const r=await stub.fetch('https://guard/check',{method:'POST',body:JSON.stringify({max,ms,cost})});need(r.ok,429,'操作过于频繁，请稍后重试')}
export function origin(req:Request){const u=new URL(req.url);need(req.headers.get('origin')===u.origin,403,'请求来源不受信任')}
export function mediaKind(mime:string,requested:string){const base=mime.split(';')[0].toLowerCase();if(requested==='audio'){need(['audio/webm','audio/ogg','audio/mp4','audio/mpeg','audio/wav'].includes(base),415,'不支持的录音格式');return 'audio'}if(['image/png','image/jpeg','image/gif','image/webp'].includes(base))return 'image';if(['video/mp4','video/webm','video/ogg','video/quicktime'].includes(base))return 'video';return 'file'}
export function publicMessage(m:any,sid:string){const {author,object_key,...rest}=m;return {...rest,authorId:author,mine:author===sid}}
