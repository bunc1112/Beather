setTimeout(()=>{console.log('FAIL timeout');process.exit(1)},20000).unref();
const net=require('net'),http=require('http');
const {Relay}=require('../src/relay.js');
// fake shoutcast: ICY 200 OK, metaint 100
const icy=net.createServer(s=>{s.once('data',()=>{s.write('ICY 200 OK\r\ncontent-type:audio/mpeg\r\nicy-metaint:100\r\nicy-br:128\r\n\r\n');
 const audio=Buffer.alloc(100,0x41); const t=Buffer.from("StreamTitle='Duško - Rujno vino';");const L=Math.ceil(t.length/16);const m=Buffer.alloc(1+L*16);m[0]=L;t.copy(m,1);
 let k=0;const iv=setInterval(()=>{s.write(Buffer.concat([audio,k%2?Buffer.from([0]):m]));if(++k>5){clearInterval(iv);s.end();}},20);});});
icy.listen(0,()=>{
const web=http.createServer((q,r)=>{ if(q.url=='/redir'){r.writeHead(302,{Location:'/list.pls'});return r.end();}
 if(q.url=='/list.pls'){r.writeHead(200,{'content-type':'audio/x-scpls'});return r.end('[playlist]\nFile1=http://127.0.0.1:'+icy.address().port+'/;\n');}
 if(q.url=='/hls'){r.writeHead(200,{'content-type':'application/vnd.apple.mpegurl'});return r.end('#EXTM3U\n#EXT-X-VERSION:3\n');}
 if(q.url=='/page'){r.writeHead(200,{'content-type':'text/html'});return r.end('<html>hi</html>');}});
web.listen(0,async()=>{
 const titles=[],results=[];let allA=false;const R=new Relay((tag,t)=>titles.push(t),(tag,i)=>console.log('info',i.bitrate));await R.start();
 const base='http://127.0.0.1:'+web.address().port;
 for (const p of ['/redir','/hls','/page']){
  const u=R.wrap(base+p,1);
  await new Promise(ok=>http.get(u,res=>{let n=0,b=[];res.on('data',c=>{n+=c.length;b.push(c)});res.on('end',()=>{const all=Buffer.concat(b);results.push(res.statusCode);if(p=='/redir')allA=n>0&&all.every(x=>x==0x41);console.log(p,res.statusCode,res.headers['content-type'],res.headers['x-hls']||'',n,'onlyA='+(n>0&&all.every(x=>x==0x41)));ok();});}));
 }
 console.log('titles',titles);
 const ok=results.join(',')==='200,409,502'&&titles[0]==='Duško - Rujno vino'&&allA;
 console.log(ok?'PASS':'FAIL');process.exit(ok?0:1);});});
