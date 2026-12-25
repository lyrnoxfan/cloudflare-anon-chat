// Run the Worker and Durable Object handlers against the actual migrations, without workerd.
import {test} from 'node:test';
import assert from 'node:assert/strict';
import {DatabaseSync} from 'node:sqlite';
import {readFileSync,readdirSync} from 'node:fs';
import {registerHooks} from 'node:module';
import ts from 'typescript';

const src=new URL('../src/',import.meta.url).href;
const hooks=registerHooks({
  resolve(specifier,context,next){
    if(context.parentURL?.startsWith(src)&&specifier.startsWith('./'))specifier+='.ts';
    return next(specifier,context);
  },
  load(url,context,next){
    if(!url.startsWith(src)||!url.endsWith('.ts'))return next(url,context);
    const {outputText}=ts.transpileModule(readFileSync(new URL(url),'utf8'),{
      compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ESNext}
    });
    return {format:'module',source:outputText,shortCircuit:true};
  }
});
const {default:worker,ChatRoom}=await import('../src/index.ts');
hooks.deregister();

async function fixture(t){
  const db=new DatabaseSync(':memory:');t.after(()=>db.close());
  for(const name of readdirSync('migrations').filter(n=>n.endsWith('.sql')).sort()){
    db.exec(readFileSync(`migrations/${name}`,'utf8'));
  }
  const sockets=[],origin='https://chat.test';
  const env={
    APP_SECRET:'x'.repeat(32),
    DB:{prepare(sql){
      const stmt=db.prepare(sql);
      return {bind:(...args)=>({first:()=>stmt.get(...args)??null,run:()=>stmt.run(...args),all:()=>({results:stmt.all(...args)})})};
    }},
    GUARD:{idFromName:k=>k,get:()=>({fetch:()=>new Response()})},
    ROOMS:{idFromName:k=>k,get:()=>room}
  };
  const room=new ChatRoom({getWebSockets:()=>sockets},env);
  let cookie='';
  function request(path,body){
    return worker.fetch(new Request(origin+path,{
      headers:{origin,cookie},method:body?'POST':'GET',body:JSON.stringify(body)
    }),env);
  }
  const login=await request('/api/session',{nickname:'轻聊🌙'});
  assert.equal(login.status,200);
  cookie=login.headers.get('set-cookie').split(';')[0];
  const {id}=await login.json();
  function listen(sid){
    const events=[];
    sockets.push({readyState:1,deserializeAttachment:()=>({sid,until:Date.now()+60000}),send:data=>events.push(JSON.parse(data))});
    return events;
  }
  return {request,db,id,listen};
}

test('concurrent send retries preserve Unicode and broadcast once per socket with the correct mine flag',async t=>{
  const {request,id,listen}=await fixture(t);
  const sender=listen(id),peer=listen('peer'),otherTab=listen(id),otherPeer=listen('other');
  const send=()=>request('/api/r/lobby/send',{text:'消息',clientId:'fixed'});
  const responses=await Promise.all([send(),send()]);
  const [x,y]=await Promise.all(responses.map(r=>r.json()));
  assert.equal(responses[0].status,200);assert.deepEqual(x,y);
  assert.equal(x.message.nickname,'轻聊🌙');assert.equal(x.message.mine,true);
  for(const events of [sender,otherTab])assert.deepEqual(events,[{type:'message',message:x.message}]);
  for(const events of [peer,otherPeer])assert.deepEqual(events,[{type:'message',message:{...x.message,mine:false}}]);
});

test('history follows the composite index across equal timestamps without gaps',async t=>{
  const {request,db}=await fixture(t);
  const insert=db.prepare("INSERT INTO messages(id,room_id,author,nickname,client_id,kind,created) VALUES(?,'lobby','abc','a',?,'text',100)");
  const ids=Array.from({length:101},(_,i)=>String(i).padStart(3,'0'));
  for(const id of ids)insert.run(id,id);
  let cursor=null,seen=[];
  do{
    const page=await (await request('/api/r/lobby/history'+(cursor?'?before='+encodeURIComponent(cursor):''))).json();
    assert.ok(page.messages.length<=50);seen.unshift(...page.messages.map(m=>m.id));cursor=page.next;
    assert.ok(seen.length<=ids.length);
  }while(cursor);
  assert.deepEqual(seen,ids);
});

test('private history requires a current grant; a missing room is still distinct',async t=>{
  const {request,db,id}=await fixture(t);
  const status=async()=>(await request('/api/r/private/history')).status;
  assert.equal(await status(),404);
  db.exec("INSERT INTO rooms(id,name,kind,created) VALUES('private','测试','private',0)");
  assert.equal(await status(),403);
  db.prepare("INSERT INTO room_sessions VALUES('private',?,?)").run(id,Date.now()+60000);
  assert.equal(await status(),200);
  db.exec('UPDATE room_sessions SET expires=0');assert.equal(await status(),403);
});
