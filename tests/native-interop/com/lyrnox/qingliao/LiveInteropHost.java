package com.lyrnox.qingliao;
import java.io.*;
import java.lang.reflect.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import org.webrtc.DataChannel;
import sun.misc.Unsafe;

/** Executes the actual Activity transfer methods with host-only I/O/channel adapters.
 * No Activity lifecycle, SAF provider, WebRTC/JNI or network is emulated as verified. */
public final class LiveInteropHost {
 static final Class<?> T;
 static final Unsafe U;
 static {try{T=Class.forName("com.lyrnox.qingliao.LiveFileActivity$Transfer");Field f=Unsafe.class.getDeclaredField("theUnsafe");f.setAccessible(true);U=(Unsafe)f.get(null);}catch(Exception e){throw new RuntimeException(e);}}
 static Object get(Object o,String n)throws Exception{Field f=o.getClass().getDeclaredField(n);f.setAccessible(true);return f.get(o);}
 static void set(Object o,String n,Object v)throws Exception{Field f=o.getClass().getDeclaredField(n);f.setAccessible(true);f.set(o,v);}
 static Object call(Object o,String n,Class<?>[] types,Object... args)throws Exception{Method m=o.getClass().getDeclaredMethod(n,types);m.setAccessible(true);try{return m.invoke(o,args);}catch(InvocationTargetException e){throw new RuntimeException(e.getCause());}}
 static final class Channel extends DataChannel {
  final JSONArray sent=new JSONArray();boolean failDone;Observer observer;
  Channel(){super(1);}
  @Override public boolean send(Buffer b){byte[] a=new byte[b.data.remaining()];b.data.get(a);String t=new String(a,StandardCharsets.UTF_8);if(!b.binary&&failDone&&t.contains("\"done\""))return false;try{sent.put(new JSONObject().put("binary",b.binary).put("data",Base64.getEncoder().encodeToString(a)));return true;}catch(Exception e){throw new RuntimeException(e);}}
  @Override public void registerObserver(Observer o){observer=o;}
  @Override public State state(){return State.OPEN;}
  @Override public long bufferedAmount(){return 0;}
  @Override public void close(){} @Override public void dispose(){} @Override public void unregisterObserver(){observer=null;}
 }
 static String failure;
 static Object guarded(String name,Class<?>[] types,Object... args)throws Exception{
  failure=null;Class<?> work=Class.forName("com.lyrnox.qingliao.LiveFileActivity$Work");
  Object action=Proxy.newProxyInstance(work.getClassLoader(),new Class[]{work},(p,m,a)->{try{return call(activity,name,types,args);}catch(Exception e){failure=e.toString();throw e;}});
  return call(activity,"guard",new Class[]{work},action);
 }
 static ExecutorService executor;
 static LiveFileActivity activity;static Object transfer;static Channel channel;static ByteArrayOutputStream output;
 static JSONObject run(JSONObject cmd)throws Exception{
  String op=cmd.getString("op");String error=null;failure=null;
  if(op.equals("init")){
   if(executor!=null)executor.shutdownNow();executor=Executors.newSingleThreadScheduledExecutor();
   activity=(LiveFileActivity)U.allocateInstance(LiveFileActivity.class);set(activity,"io",executor);set(activity,"foreground",true);
   Constructor<?> c=T.getDeclaredConstructors()[0];c.setAccessible(true);
   boolean sending=cmd.getBoolean("sending");transfer=c.newInstance("00000000-0000-0000-0000-000000000001","00000000-0000-0000-0000-000000000002",sending,false,sending?"connected":"connected");set(activity,"active",transfer);
   channel=new Channel();set(transfer,"dc",channel);output=new ByteArrayOutputStream();
   if(sending){byte[] data=Base64.getDecoder().decode(cmd.getString("data"));set(transfer,"name",cmd.getString("name"));set(transfer,"length",(long)data.length);set(transfer,"in",new ByteArrayInputStream(data));}
   call(activity,"channel",new Class[]{T,DataChannel.class},transfer,channel);
  }else try{
   if(op.equals("packet")){channel.observer.onMessage(new DataChannel.Buffer(ByteBuffer.wrap(Base64.getDecoder().decode(cmd.getString("data"))),cmd.getBoolean("binary")));executor.submit(()->{}).get();}
   else if(op.equals("save")){set(transfer,"out",output);set(transfer,"phase","receiving");channel.send(new DataChannel.Buffer(ByteBuffer.wrap("{\"op\":\"ready\"}".getBytes(StandardCharsets.UTF_8)),false));}
   else if(op.equals("tick"))guarded("tick",new Class[]{});
   else if(op.equals("failDone"))channel.failDone=true;
   else if(op.equals("cancel"))call(activity,"end",new Class[]{String.class,boolean.class},"test disconnect",false);
   else throw new IllegalArgumentException(op);
  }catch(Exception e){error=e.toString();}
  JSONObject result=new JSONObject().put("phase",get(transfer,"phase")).put("written",get(transfer,"written")).put("ack",get(transfer,"ack")).put("active",get(activity,"active")==transfer).put("messages",new JSONArray(channel.sent.toString())).put("output",Base64.getEncoder().encodeToString(output.toByteArray()));while(channel.sent.length()>0)channel.sent.remove(0);if(error!=null||failure!=null)result.put("error",error!=null?error:failure);return result;
 }
 public static void main(String[] args)throws Exception {BufferedReader input=new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8));for(String line;(line=input.readLine())!=null;){try{System.out.println(run(new JSONObject(line)));}catch(Throwable e){e.printStackTrace(System.err);System.out.println(new JSONObject().put("fatal",e.toString()));}}if(executor!=null)executor.shutdownNow();}
}
