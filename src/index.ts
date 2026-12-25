import {AwsClient} from 'aws4fetch';
import {Env,Session,LIMITS,Fault,need,id,now,text,cid,json,body,session,roomAuth,rate,origin,sha,password,equal,signed,capability,verifyCap,mediaKind,publicMessage,normalizeNickname,normalizeUsername,friendCode} from './shared';
import {relayServers,liveRelayReady} from './live';
export {ChatRoom} from './room';
export class Guard {
 constructor(private state:DurableObjectState){}
 async fetch(req:Request){const {max,ms,cost}=await req.json() as any;return this.state.blockConcurrencyWhile(async()=>{let c=await this.state.storage.get<{n:number;exp:number}>('c');if(!c||c.exp<=now())c={n:0,exp:now()+ms};if(c.n+cost>max)return json({},429);c.n+=cost;await this.state.storage.put('c',c);await this.state.storage.setAlarm(c.exp);return json({})})}
 async alarm(){await this.state.storage.deleteAll()}
}
export async function sweep(env:Env){
 const old=await env.DB.prepare("SELECT * FROM uploads WHERE expires<? AND status!='complete' LIMIT 100").bind(now()-300000).all<any>();
 for(const u of old.results){await env.MEDIA.delete([u.staging_key,u.final_key]);await env.DB.prepare('DELETE FROM uploads WHERE id=?').bind(u.id).run()}
 const garbage=await env.DB.prepare('SELECT object_key FROM garbage WHERE created<? LIMIT 100').bind(now()).all<any>();for(const g of garbage.results){await env.MEDIA.delete(g.object_key);await env.DB.prepare('DELETE FROM garbage WHERE object_key=?').bind(g.object_key).run()}
 const completed=await env.DB.prepare("SELECT id,staging_key FROM uploads WHERE status='complete' AND expires<? LIMIT 100").bind(now()-300000).all<any>();for(const u of completed.results){await env.MEDIA.delete(u.staging_key);await env.DB.prepare('DELETE FROM uploads WHERE id=?').bind(u.id).run()}
 await env.DB.prepare('DELETE FROM room_sessions WHERE expires<?').bind(now()).run();
 // Expired anonymous sessions are purged once no room grant still references them; authorship on stored
 // messages is denormalized in messages.nickname, so removing the auth row never alters chat history.
 await env.DB.prepare('DELETE FROM anonymous_sessions WHERE expires<? AND id NOT IN (SELECT session_id FROM room_sessions)').bind(now()).run();
 // Drop ended call records/participants older than 7 days so calls/call_participants do not grow unbounded.
 const callCutoff=now()-7*86400000;
 await env.DB.prepare('DELETE FROM call_participants WHERE call_id IN (SELECT id FROM calls WHERE ended IS NOT NULL AND ended<?)').bind(callCutoff).run();
 await env.DB.prepare('DELETE FROM calls WHERE ended IS NOT NULL AND ended<?').bind(callCutoff).run();
}
const USERNAME_RE=/^[a-z0-9_.-]{3,24}$/;
function authCookie(url:URL,token:string){
  const secure=url.protocol==='https:'?'; Secure':'';
  return `chat=${token}; HttpOnly; SameSite=Strict; Path=/; Max-Age=604800${secure}`
}
function validCredentials(username:string,password:string){
  need(USERNAME_RE.test(username),400,'账号需为 3–24 位字母、数字、下划线、点或连字符');
  need(password.length>=6&&password.length<=64,400,'密码长度需为 6–64 位');
}
async function optionalSession(req:Request,env:Env):Promise<Session|null>{
  try{return await session(req,env)}catch{return null}
}
async function sessionPayload(env:Env,s:Session){
  let account:any=null;
  if(s.user_id){account=await env.DB.prepare('SELECT username FROM accounts WHERE id=?').bind(s.user_id).first<any>()}
  return {...s,account:account?{username:account.username}:null,limits:LIMITS,sfu:!!(env.SFU_APP_ID&&env.SFU_APP_SECRET)}
}
export default {
 async scheduled(_e:ScheduledController,env:Env,ctx:ExecutionContext){ctx.waitUntil(sweep(env))},
 async fetch(req:Request,env:Env):Promise<Response>{try{
 const url=new URL(req.url),p=url.pathname;
 if(p.startsWith('/api/')){
   need(env.APP_SECRET?.length>=32,503,'服务端安全密钥尚未配置');
   if(req.method!=='GET'||req.headers.get('upgrade')==='websocket')origin(req);
   const ip=req.headers.get('cf-connecting-ip')||'local';
   if(p==='/api/session'&&req.method==='POST'){
     await rate(env,'session:'+ip,30,3600000);const b=await body(req);const nickname=normalizeNickname(text(b.nickname,LIMITS.nickname));need(nickname.length>=1,400,'昵称不能为空');let s:Session|null=null;try{s=await session(req,env)}catch{}
     if(s){await env.DB.prepare('UPDATE anonymous_sessions SET nickname=? WHERE id=?').bind(nickname,s.id).run();if(s.user_id)await env.DB.prepare('UPDATE accounts SET nickname=? WHERE id=?').bind(nickname,s.user_id).run();return json(await sessionPayload(env,{...s,nickname}))}
     const token=id()+id();s={id:id(),nickname,expires:now()+LIMITS.sessionMs};await env.DB.prepare('INSERT INTO anonymous_sessions(id,token_hash,nickname,created,expires) VALUES(?,?,?,?,?)').bind(s.id,await sha(token),nickname,now(),s.expires).run();
     const secure=url.protocol==='https:'?'; Secure':'';need(secure||env.DEV_LOCAL==='true',503,'生产环境必须使用 HTTPS');return json(await sessionPayload(env,s),200,{'Set-Cookie':`chat=${token}; HttpOnly; SameSite=Strict; Path=/; Max-Age=604800${secure}`})
   }
   if(p==='/api/auth/register'&&req.method==='POST'){
     await rate(env,'auth:ip:'+ip,20,3600000);
     const b=await body(req),username=normalizeUsername(text(b.username,24,3)),pw=text(b.password,64,6),nickname=normalizeNickname(text(b.nickname,LIMITS.nickname));
     validCredentials(username,pw);
     const exists=await env.DB.prepare('SELECT id FROM accounts WHERE username=?').bind(username).first<any>();
     need(!exists,409,'账号已存在，请直接登录');
     const salt=id(),hash=await password(pw,salt,100000),uid=id();
     await env.DB.prepare('INSERT INTO accounts(id,username,nickname,password_hash,salt,iterations,created) VALUES(?,?,?,?,?,?,?)').bind(uid,username,nickname,hash,salt,100000,now()).run();
     let s=await optionalSession(req,env),token='';
     if(s){
       await env.DB.prepare('UPDATE anonymous_sessions SET user_id=?,nickname=? WHERE id=?').bind(uid,nickname,s.id).run();
       await env.DB.prepare('UPDATE rooms SET owner_user=? WHERE owner_session=? AND owner_user IS NULL').bind(uid,s.id).run();
       s={...s,user_id:uid,nickname};
     }else{
       token=id()+id();s={id:id(),nickname,expires:now()+LIMITS.sessionMs,user_id:uid};
       await env.DB.prepare('INSERT INTO anonymous_sessions(id,token_hash,nickname,created,expires,user_id) VALUES(?,?,?,?,?,?)').bind(s.id,await sha(token),nickname,now(),s.expires,uid).run();
     }
     const headers:Record<string,string>={};
     if(token)headers['Set-Cookie']=authCookie(url,token);
     return json(await sessionPayload(env,s),200,headers);
   }
   if(p==='/api/auth/login'&&req.method==='POST'){
     await rate(env,'auth:ip:'+ip,40,600000);
     const b=await body(req),username=normalizeUsername(text(b.username,24,3)),pw=text(b.password,64,6);
     validCredentials(username,pw);
     await rate(env,'auth:u:'+username,20,600000);
     const a=await env.DB.prepare('SELECT * FROM accounts WHERE username=?').bind(username).first<any>();
     need(a&&equal(await password(pw,a.salt,a.iterations),a.password_hash),401,'账号或密码不正确');
     let s=await env.DB.prepare('SELECT id,nickname,expires,user_id FROM anonymous_sessions WHERE user_id=? AND expires>? ORDER BY created DESC LIMIT 1').bind(a.id,now()).first<Session>();
     const token=id()+id();
     if(s){
       const expires=now()+LIMITS.sessionMs;
       await env.DB.prepare('UPDATE anonymous_sessions SET token_hash=?,nickname=?,expires=? WHERE id=?').bind(await sha(token),a.nickname,expires,s.id).run();
       s={...s,nickname:a.nickname,expires,user_id:a.id};
     }else{
       s={id:id(),nickname:a.nickname,expires:now()+LIMITS.sessionMs,user_id:a.id};
       await env.DB.prepare('INSERT INTO anonymous_sessions(id,token_hash,nickname,created,expires,user_id) VALUES(?,?,?,?,?,?)').bind(s.id,await sha(token),a.nickname,now(),s.expires,a.id).run();
     }
     return json(await sessionPayload(env,s),200,{'Set-Cookie':authCookie(url,token)});
   }
   const s=await session(req,env);
   if(p==='/api/session'&&req.method==='GET')return json(await sessionPayload(env,s));
   if(p==='/api/auth/me'&&req.method==='GET')return json(await sessionPayload(env,s));
   if(p==='/api/auth/password'&&req.method==='POST'){
     need(s.user_id,401,'请先登录账号');
     const b=await body(req),current=text(b.current,64,6),next=text(b.next,64,6);
     need(next.length>=6&&next.length<=64,400,'新密码长度需为 6–64 位');
     const a=await env.DB.prepare('SELECT * FROM accounts WHERE id=?').bind(s.user_id).first<any>();need(a,401,'账号不存在');
     need(equal(await password(current,a.salt,a.iterations),a.password_hash),403,'当前密码不正确');
     const salt=id(),hash=await password(next,salt,100000);
     await env.DB.prepare('UPDATE accounts SET password_hash=?,salt=?,iterations=100000 WHERE id=?').bind(hash,salt,a.id).run();
     return json({ok:true});
   }
   if(p==='/api/friend-code'&&req.method==='POST'){
     await rate(env,'friend:'+s.id,60,3600000);
     let room:any=null;
     if(s.user_id){
       room=await env.DB.prepare("SELECT * FROM rooms WHERE owner_user=? AND kind='private' AND friend_code IS NOT NULL AND status='active' ORDER BY created DESC LIMIT 1").bind(s.user_id).first<any>();
     }else{
       room=await env.DB.prepare("SELECT * FROM rooms WHERE owner_session=? AND kind='private' AND friend_code IS NOT NULL AND status='active' ORDER BY created DESC LIMIT 1").bind(s.id).first<any>();
     }
     if(!room){
       const name=text(`${s.nickname} 的好友房`,LIMITS.roomName);
       const pw=id().replace(/-/g,'').slice(0,20),salt=id(),hash=await password(pw,salt,100000),uid=s.user_id||null;
       for(let attempt=0;attempt<8;attempt++){
         const n=crypto.getRandomValues(new Uint32Array(2));const rid=String(1000000000+Number(((BigInt(n[0])<<32n)|BigInt(n[1]))%9000000000n));
         const code=friendCode(rid,s.nickname,pw);
         try{
           await env.DB.batch([
             env.DB.prepare("INSERT INTO rooms(id,name,kind,password_hash,salt,iterations,created,owner_session,owner_user,friend_code) VALUES(?,?,'private',?,?,?,?,?,?,?)").bind(rid,name,hash,salt,100000,now(),s.id,uid,code),
             env.DB.prepare('INSERT INTO room_sessions(room_id,session_id,expires) VALUES(?,?,?) ON CONFLICT(room_id,session_id) DO UPDATE SET expires=excluded.expires').bind(rid,s.id,now()+LIMITS.grantMs),
           ]);
           room={id:rid,name,friend_code:code};break;
         }catch(e){if(!/UNIQUE constraint failed: rooms\.id/i.test(String(e)))throw e}
       }
       need(room,503,'暂时无法创建好友房，请稍后重试');
     }else{
       await env.DB.prepare('INSERT INTO room_sessions(room_id,session_id,expires) VALUES(?,?,?) ON CONFLICT(room_id,session_id) DO UPDATE SET expires=excluded.expires').bind(room.id,s.id,now()+LIMITS.grantMs).run();
     }
     return json({roomId:room.id,name:room.name,code:room.friend_code});
   }
   if(p==='/api/rooms'&&req.method==='POST'){
     await rate(env,'create:ip:'+ip,30,3600000);await rate(env,'create:s:'+s.id,30,3600000);const b=await body(req);const name=text(b.name,LIMITS.roomName),pw=text(b.password,LIMITS.passwordMax,LIMITS.passwordMin),salt=id(),hash=await password(pw,salt);need(pw.length>=8,400,'房间口令至少 8 个字符');
     const customRaw=b.roomId??b.customId;
     if(customRaw!==undefined&&customRaw!==null&&String(customRaw).trim()!==''){
       const rid=text(String(customRaw).trim(),24,3);
       need(/^[A-Za-z0-9-]{3,24}$/.test(rid),400,'房间号需为 3–24 位字母、数字或连字符');
       need(rid.toLowerCase()!=='lobby',400,'该房间号不可用');
       const exists=await env.DB.prepare('SELECT id FROM rooms WHERE id=?').bind(rid).first<any>();
       need(!exists,409,'房间号已被占用，请换一个');
       try{
         await env.DB.batch([
           env.DB.prepare("INSERT INTO rooms(id,name,kind,password_hash,salt,iterations,created,owner_session,owner_user) VALUES(?,?,'private',?,?,?,?,?,?)").bind(rid,name,hash,salt,100000,now(),s.id,s.user_id||null),
           env.DB.prepare('INSERT INTO room_sessions(room_id,session_id,expires) VALUES(?,?,?)').bind(rid,s.id,now()+LIMITS.grantMs),
         ]);
         return json({id:rid,name,kind:'private'},201);
       }catch(e){if(/UNIQUE constraint failed/i.test(String(e)))throw new Fault(409,'房间号已被占用，请换一个');throw e}
     }
     // Private room IDs double as shareable numbers. Existing UUID room IDs remain valid.
     for(let attempt=0;attempt<8;attempt++){
       const n=crypto.getRandomValues(new Uint32Array(2));const room=String(1000000000+Number(((BigInt(n[0])<<32n)|BigInt(n[1]))%9000000000n));
       try{await env.DB.batch([env.DB.prepare("INSERT INTO rooms(id,name,kind,password_hash,salt,iterations,created,owner_session,owner_user) VALUES(?,?,'private',?,?,?,?,?,?)").bind(room,name,hash,salt,100000,now(),s.id,s.user_id||null),env.DB.prepare('INSERT INTO room_sessions(room_id,session_id,expires) VALUES(?,?,?)').bind(room,s.id,now()+LIMITS.grantMs)]);return json({id:room,name,kind:'private'},201)}catch(e){if(!/UNIQUE constraint failed: rooms\.id/i.test(String(e)))throw e}
     }
     throw new Fault(503,'暂时无法创建房间，请稍后重试');
   }
   const m=p.match(/^\/api\/r\/([a-zA-Z0-9-]{1,80})\/([a-z-]+)(?:\/([a-zA-Z0-9-]{1,80}))?$/);need(m,404,'接口不存在');const [,rid,op,arg]=m;
   if(op==='join'&&req.method==='POST'){
     await rate(env,'join:ip:'+ip,40,60000);await rate(env,'join:ip:'+ip+':'+rid,10,60000);await rate(env,'join:s:'+s.id+':'+rid,10,60000);const r=await env.DB.prepare("SELECT * FROM rooms WHERE id=? AND status='active'").bind(rid).first<any>();need(r,404,'房间不存在');if(r.kind==='private'){const b=await body(req);const pw=text(b.password,LIMITS.passwordMax,LIMITS.passwordMin);need(equal(await password(pw,r.salt,r.iterations),r.password_hash),403,'房间口令不正确');await env.DB.prepare('INSERT INTO room_sessions(room_id,session_id,expires) VALUES(?,?,?) ON CONFLICT(room_id,session_id) DO UPDATE SET expires=excluded.expires').bind(rid,s.id,now()+LIMITS.grantMs).run()}return json({id:r.id,name:r.name,kind:r.kind})
   }
   const room=await roomAuth(env,rid,s);
   if(op==='live-relay'&&req.method==='POST'){
     need(room.kind==='private'&&env.LIVE_RELAY_ENABLED==='true'&&liveRelayReady(env),503,'此房间未启用服务器中继');
     await rate(env,'live-turn:s:'+s.id,4,600000);await rate(env,'live-turn:ip:'+ip,12,600000);
     return json({iceServers:await relayServers(env,s.id)});
   }
   if(op==='upload-content'&&req.method==='PUT'){
     const u=await env.DB.prepare("SELECT * FROM uploads WHERE id=? AND room_id=? AND author=? AND status='pending' AND expires>?").bind(arg,rid,s.id,now()).first<any>();need(u,403,'上传授权无效或已过期');
     need(Number(req.headers.get('content-length'))===u.size,413,'上传大小与授权不符');need(req.headers.get('content-type')===u.mime,415,'上传类型与授权不符');need(req.body,400,'上传内容缺失');
     await rate(env,'proxy-put:'+s.id,10,3600000);await rate(env,'proxy-putip:'+ip,30,3600000);await rate(env,'proxy-bytes:'+s.id,200*1024**2,3600000,u.size);await rate(env,'proxy-bytesip:'+ip,500*1024**2,3600000,u.size);
     const attemptKey='staging/'+u.id+'/'+id();let committed=false;
     try{
       const stored=await env.MEDIA.put(attemptKey,req.body,{httpMetadata:{contentType:u.mime}});need(stored.size===u.size,413,'实际文件大小与授权不符');
       const update=await env.DB.prepare("UPDATE uploads SET staging_key=? WHERE id=? AND room_id=? AND author=? AND status='pending' AND expires>? AND staging_key=?").bind(attemptKey,u.id,rid,s.id,now(),u.staging_key).run();need(update.meta.changes===1,409,'上传状态已变化，请重新上传');committed=true;
       await env.MEDIA.delete(u.staging_key);return json({})
     }catch(e){if(!committed)await env.MEDIA.delete(attemptKey).catch(()=>{});throw e}
   }
   if(op==='download'&&req.method==='GET'){
     const media=await env.DB.prepare('SELECT * FROM messages WHERE id=? AND room_id=? AND deleted=0 AND object_key IS NOT NULL').bind(arg,rid).first<any>();need(media,404,'文件不存在或已被删除');const scope=`download:${s.id}:${rid}:${arg}`;
     if(!url.searchParams.has('ticket'))return json({url:`${p}?ticket=${await capability(env,scope,now()+60000)}`});
     await verifyCap(env,url.searchParams.get('ticket'),scope);const object=await env.MEDIA.get(media.object_key,{range:req.headers});need(object,404,'文件不存在');
     const h=new Headers({'Content-Type':media.kind==='file'?'application/octet-stream':media.mime,'Cache-Control':'private, no-store','X-Content-Type-Options':'nosniff','Content-Disposition':`${media.kind==='file'?'attachment':'inline'}; filename*=UTF-8''${encodeURIComponent(media.filename||'file')}`,'Accept-Ranges':'bytes','Cross-Origin-Resource-Policy':'same-origin','Content-Security-Policy':"default-src 'none'; sandbox"});
     let status=200;if(object.range){const range=object.range as {offset?:number;length?:number;suffix?:number};const start=range.suffix!=null?Math.max(0,object.size-range.suffix):(range.offset||0),length=range.suffix!=null?Math.min(object.size,range.suffix):(range.length||object.size-start);h.set('Content-Range',`bytes ${start}-${start+length-1}/${object.size}`);h.set('Content-Length',String(length));status=206}else h.set('Content-Length',String(object.size));return new Response(object.body,{status,headers:h})
   }
   if(op==='local-upload'&&req.method==='PUT'){
     need(env.DEV_LOCAL==='true'&&['localhost','127.0.0.1'].includes(url.hostname),404);const u=await env.DB.prepare("SELECT * FROM uploads WHERE id=? AND room_id=? AND author=? AND status='pending' AND expires>?").bind(arg,rid,s.id,now()).first<any>();need(u,403);need(req.headers.get('content-type')===u.mime,415);need(Number(req.headers.get('content-length'))===u.size,413);await env.MEDIA.put(u.staging_key,req.body,{httpMetadata:{contentType:u.mime}});return json({})
   }
   // One persistent authority per room orders writes and broadcasts. Client headers are replaced.
    // Headers are byte strings. Escape UTF-16 code units (including emoji pairs) as JSON.
    const encoded=JSON.stringify(s).replace(/[^\x20-\x7e]/g,c=>'\\u'+c.charCodeAt(0).toString(16).padStart(4,'0'));
    const headers=new Headers(req.headers);headers.set('x-chat-session',encoded);headers.set('x-chat-room',rid);headers.set('x-chat-ip',ip);
   return await env.ROOMS.get(env.ROOMS.idFromName(rid)).fetch(new Request(req,{headers}));
 }
 const res=await env.ASSETS.fetch(req);const h=new Headers(res.headers);h.set('X-Content-Type-Options','nosniff');h.set('Referrer-Policy','no-referrer');h.set('Permissions-Policy','camera=(self), microphone=(self), display-capture=(self)');h.set('Content-Security-Policy',"default-src 'self'; script-src 'self' https://static.cloudflareinsights.com; style-src 'self'; img-src 'self' blob:; media-src 'self' blob:; connect-src 'self' wss: https://*.r2.cloudflarestorage.com https://cloudflareinsights.com; frame-ancestors 'none'; base-uri 'none'; form-action 'self'");return new Response(res.body,{status:res.status,headers:h});
 }catch(e){console.error('chat request failure',new URL(req.url).pathname,e instanceof Error?e.name+': '+e.message:'unknown');if(e instanceof Fault)return json({error:e.message},e.status);return json({error:'服务暂时不可用，请稍后重试'},500)}}
} satisfies ExportedHandler<Env>;
export async function uploadURL(env:Env,u:any,base:string){if(env.DEV_LOCAL==='true'&&['localhost','127.0.0.1'].includes(new URL(base).hostname))return new URL(`/api/r/${u.room_id}/local-upload/${u.id}`,base).href;
 if(!env.R2_ACCOUNT_ID||!env.R2_ACCESS_KEY_ID||!env.R2_SECRET_ACCESS_KEY)return new URL(`/api/r/${u.room_id}/upload-content/${u.id}`,base).href;
 const client=new AwsClient({accessKeyId:env.R2_ACCESS_KEY_ID,secretAccessKey:env.R2_SECRET_ACCESS_KEY,service:'s3',region:'auto'});
 const target=`https://${env.R2_ACCOUNT_ID}.r2.cloudflarestorage.com/${env.R2_BUCKET}/${u.staging_key}?X-Amz-Expires=120`;
 const signed=await client.sign(target,{method:'PUT',headers:{'Content-Type':u.mime,'Content-Length':String(u.size)},aws:{signQuery:true,allHeaders:true}});return signed.url}
