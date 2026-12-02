package com.lyrnox.qingliao;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import org.webrtc.DataChannel;
/** Host-only production-method streaming check. No Android lifecycle, SAF or network claim. */
public final class LiveStreamHostCheck {
 static final long TOTAL=4294967313L;static final int CHUNK=16384,WINDOW=524288;
 static class DigestChannel extends LiveInteropHost.Channel {
  final MessageDigest digest;long sent,ack;int peakChunk;boolean ended;
  DigestChannel()throws Exception{digest=MessageDigest.getInstance("SHA-256");}
  @Override public boolean send(DataChannel.Buffer b){if(b.binary){int n=b.data.remaining();if(n<1||n>CHUNK)throw new AssertionError("chunk");peakChunk=Math.max(peakChunk,n);sent+=n;digest.update(b.data);}else try{byte[] a=new byte[b.data.remaining()];b.data.get(a);JSONObject v=new JSONObject(new String(a,StandardCharsets.UTF_8));if(v.optString("op").equals("end"))ended=true;if(v.optString("op").equals("ack"))ack=v.getLong("offset");}catch(Exception e){throw new RuntimeException(e);}return true;}
 }
 static class PatternInput extends InputStream {
  long left=TOTAL;int maxRequest;final MessageDigest digest;
  PatternInput()throws Exception{digest=MessageDigest.getInstance("SHA-256");}
  @Override public int read(){return left==0?-1:0;}
  @Override public int read(byte[] b,int off,int len){if(left==0)return -1;maxRequest=Math.max(maxRequest,len);int n=(int)Math.min(left,len);for(int i=0;i<n;i++)b[off+i]=(byte)((i*31+19)%256);digest.update(b,off,n);left-=n;return n;}
 }
 static void packet(Object s,JSONObject v)throws Exception{LiveInteropHost.call(LiveInteropHost.activity,"packet",new Class[]{LiveInteropHost.T,byte[].class,boolean.class},s,v.toString().getBytes(StandardCharsets.UTF_8),false);}
 static String hex(byte[] a){return HexFormat.of().formatHex(a);}
 public static void main(String[] args)throws Exception{
  try{
   LiveInteropHost.run(new JSONObject().put("op","init").put("sending",true).put("name","large.arbitrary").put("data",""));
   Object s=LiveInteropHost.transfer;DigestChannel channel=new DigestChannel();PatternInput input=new PatternInput();
   LiveInteropHost.set(s,"dc",channel);LiveInteropHost.set(s,"phase","sending");LiveInteropHost.set(s,"length",TOTAL);LiveInteropHost.set(s,"in",input);
   long peakWindow=0;
   while(!channel.ended){LiveInteropHost.call(LiveInteropHost.activity,"tick",new Class[]{});long written=(long)LiveInteropHost.get(s,"written"),ack=(long)LiveInteropHost.get(s,"ack");peakWindow=Math.max(peakWindow,written-ack);if(written-ack>WINDOW)throw new AssertionError("window");packet(s,new JSONObject().put("op","ack").put("offset",written));}
   String sha=hex(channel.digest.digest());if(channel.sent!=TOTAL||input.left!=0||input.maxRequest>CHUNK||!sha.equals(hex(input.digest.digest())))throw new AssertionError("sender length/hash");
   packet(s,new JSONObject().put("op","done"));if(LiveInteropHost.get(LiveInteropHost.activity,"active")!=null)throw new AssertionError("completion");
   System.out.println(new JSONObject().put("scope","host production Android sender, synthetic InputStream and digest DataChannel, no network or SAF").put("bytes",TOTAL).put("sha256",sha).put("maxRead",input.maxRequest).put("maxChunk",channel.peakChunk).put("maxUnacked",peakWindow));
   LiveInteropHost.run(new JSONObject().put("op","init").put("sending",false));s=LiveInteropHost.transfer;channel=new DigestChannel();LiveInteropHost.set(s,"dc",channel);LiveInteropHost.set(s,"phase","receiving");LiveInteropHost.set(s,"length",TOTAL);
   final MessageDigest received=MessageDigest.getInstance("SHA-256");final long[] count={0};
   LiveInteropHost.set(s,"out",new OutputStream(){@Override public void write(int b){throw new AssertionError("byte write");}@Override public void write(byte[] b,int off,int n){received.update(b,off,n);count[0]+=n;}});
   byte[] part=new byte[CHUNK];for(int i=0;i<CHUNK;i++)part[i]=(byte)((i*31+19)%256);
   while(count[0]<TOTAL){int n=(int)Math.min(CHUNK,TOTAL-count[0]);byte[] b=n==CHUNK?part:Arrays.copyOf(part,n);LiveInteropHost.call(LiveInteropHost.activity,"packet",new Class[]{LiveInteropHost.T,byte[].class,boolean.class},s,b,true);}
   packet(s,new JSONObject().put("op","end"));if(count[0]!=TOTAL||channel.ack!=TOTAL||!sha.equals(hex(received.digest()))||!LiveInteropHost.get(s,"phase").equals("saved"))throw new AssertionError("receiver");
   System.out.println(new JSONObject().put("scope","host production Android receiver, digest OutputStream, no network or SAF").put("bytes",count[0]).put("sha256",sha));
   for(long n:new long[]{4294967295L,4294967296L,4294967313L,9007199254740991L})if(LiveFileActivity.number(new JSONObject().put("size",n),"size")!=n)throw new AssertionError("boundary");
   for(Object n:new Object[]{-1,0.5,9007199254740992L,"42"}){boolean rejected=false;try{LiveFileActivity.number(new JSONObject().put("size",n),"size");}catch(Exception e){rejected=true;}if(!rejected)throw new AssertionError("invalid length");}
   System.out.println("Android long and JS-safe length boundaries: PASS");
  }finally{if(LiveInteropHost.executor!=null)LiveInteropHost.executor.shutdownNow();}
 }
}
