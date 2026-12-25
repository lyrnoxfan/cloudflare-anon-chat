// Real Chromium, local static assets and controlled HTTP/WebSocket ordering.
import {test} from 'node:test';
import assert from 'node:assert/strict';
import {chromium} from 'playwright';

const message=(id,text)=>({id,text,created:100,authorId:'peer',nickname:'同学',kind:'text',mine:false});
async function fixture(t,intercept=()=>false){
  const browser=await chromium.launch();t.after(()=>browser.close());
  const page=await browser.newPage({viewport:{width:320,height:640},reducedMotion:'reduce'});
  page.setDefaultTimeout(6000);
  const sockets=[],errors=[],requests=[];
  page.on('pageerror',e=>errors.push(e.message));
  await page.routeWebSocket('**/ws',socket=>{sockets.push(socket)});
  await page.route('https://chat.test/**',async route=>{
    const {pathname}=new URL(route.request().url());
    if(!pathname.startsWith('/api/'))return route.fulfill({path:'public'+(pathname==='/'?'/index.html':pathname)});
    requests.push(pathname);
    if(await intercept(pathname,route))return;
    const [, , ,id,op]=pathname.split('/');
    const json=pathname==='/api/session'?{id:'me',nickname:'我'}:
      op==='state'?{room:{id,name:id==='lobby'?'公共大厅':'超长房间名称'.repeat(8),kind:id==='lobby'?'public':'private'},call:null}:
      op==='history'?{messages:[message(id,`历史-${id}`)],next:null}:{};
    await route.fulfill({json});
  });
  await page.goto('https://chat.test/');
  await page.locator('.connection.connected').waitFor({state:'attached'});
  t.after(()=>assert.deepEqual(errors,[]));
  return {page,sockets,requests};
}

test('one initial history request; a late snapshot cannot restore a deleted live message',{timeout:20000},async t=>{
  const ready=Promise.withResolvers(),release=Promise.withResolvers();
  const {page,sockets,requests}=await fixture(t,async(path,route)=>{
    if(!path.endsWith('/history'))return false;
    ready.resolve();await release.promise;
    await route.fulfill({json:{messages:[message('a','旧内容'),message('b','同步完成')],next:null}});return true;
  });
  await ready.promise;
  sockets[0].send(JSON.stringify({type:'message',message:message('a','旧内容')}));
  sockets[0].send(JSON.stringify({type:'deleted',id:'a'}));
  await page.getByText('消息已删除').waitFor();release.resolve();
  await page.getByText('同步完成').waitFor();
  assert.equal(await page.locator('[data-id="a"] .bubble').textContent(),'消息已删除');
  assert.equal(requests.filter(p=>p.endsWith('/history')).length,1);
  assert.equal(requests.filter(p=>p.endsWith('/call-state')).length,0);
});

test('room switches isolate drafts and narrow screens keep emoji and send controls reachable',async t=>{
  const {page}=await fixture(t);
  await page.getByText('历史-lobby').waitFor();
  const input=page.locator('#messageText');
  await input.fill('大厅草稿');
  await page.click('#moreToggle');await page.click('#joinRoomMore');
  await page.fill('#joinRoomCode','1234567890');await page.fill('#joinRoomPassword','password');
  await page.click('#joinRoomForm button[type=submit]');await page.getByText('历史-1234567890').waitFor();
  assert.equal(await input.inputValue(),'');assert.equal(await page.getByText('历史-lobby').count(),0);
  await input.fill('私人草稿\n第二行');
  assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth&&document.querySelector('#send').getBoundingClientRect().right<=innerWidth));
  await page.setViewportSize({width:390,height:360});await page.click('#emojiToggle');
  assert.ok(await page.locator('#emojiPicker').evaluate(e=>{
    const r=e.getBoundingClientRect();return r.top>=document.querySelector('.topbar').getBoundingClientRect().bottom-1&&r.bottom<=innerHeight&&e.scrollHeight>e.clientHeight;
  }));
  await page.keyboard.press('Escape');await page.click('#menuToggle');await page.click('#lobby');
  await page.getByText('历史-lobby').waitFor();assert.equal(await input.inputValue(),'大厅草稿');
});

test('offscreen chat images request a fresh ticket only when approached',async t=>{
  const messages=Array.from({length:50},(_,i)=>({...message(String(i),'示例文本'.repeat(12)),created:i}));
  for(const i of [0,49])Object.assign(messages[i],{text:null,kind:'image',filename:`image-${i}.png`});
  const {page,requests}=await fixture(t,async(path,route)=>{
    if(path.endsWith('/history'))await route.fulfill({json:{messages,next:null}});
    else if(path.includes('/download/'))await route.fulfill({json:{url:'/emoji-ref/000.png'}});
    else return false;
    return true;
  });
  const imageLoaded=i=>page.waitForFunction(i=>document.querySelector(`img[alt="image-${i}.png"]`)?.naturalWidth>0,i);
  await imageLoaded(49);
  assert.equal(requests.filter(p=>p.includes('/download/')).length,1);
  await page.locator('#messages').evaluate(el=>el.scrollTop=0);
  await imageLoaded(0);
  assert.equal(requests.filter(p=>p.includes('/download/')).length,2);
});

test('a pending microphone permission result is released when the page is left',async t=>{
  const {page}=await fixture(t);
  await page.evaluate(()=>{
    navigator.mediaDevices.getUserMedia=()=>new Promise(resolve=>{
      window.finishPermission=()=>resolve({getTracks:()=>[{stop(){window.trackStopped=true}}]});
    });
  });
  await page.click('#record');
  await page.evaluate(()=>{window.dispatchEvent(new PageTransitionEvent('pagehide'));window.finishPermission()});
  await page.waitForFunction(()=>window.trackStopped);
  assert.equal(await page.locator('#recorder').isVisible(),false);
});

test('transient state failure after disconnect retries without a manual reload',async t=>{
  let states=0;
  const {page,sockets}=await fixture(t,async(path,route)=>{
    if(!path.endsWith('/state')||++states!==2)return false;
    await route.fulfill({status:503,json:{error:'暂时离线'}});return true;
  });
  await page.getByText('历史-lobby').waitFor();
  await sockets[0].close();
  await page.locator('.connection.disconnected').waitFor({state:'attached'});
  await page.locator('.connection.connected').waitFor({state:'attached',timeout:10000});
  assert.equal(states,3);assert.equal(sockets.length,2);
  sockets[1].send(JSON.stringify({type:'message',message:message('new','重连成功')}));
  await page.getByText('重连成功',{exact:true}).waitFor();
});
