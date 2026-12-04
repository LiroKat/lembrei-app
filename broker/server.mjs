import http from 'node:http';
import { readFile } from 'node:fs/promises';
import { createPublicKey } from 'node:crypto';
import { pathToFileURL } from 'node:url';
import { Broker } from './broker.mjs';

export function createBrokerServer(keys) {
  const broker=new Broker(keys);
  const server=http.createServer(async(req,res)=>{
    res.setHeader('Cache-Control','no-store');res.setHeader('Content-Type','application/json');
    if(req.method!=='POST' || !['/envelopes','/poll','/ack'].includes(req.url)){res.writeHead(404).end('{}');return;}
    try {
      let length=0;const chunks=[];
      for await(const chunk of req){length+=chunk.length;if(length>150000){res.writeHead(413).end('{}');return;}chunks.push(chunk);}
      const value=JSON.parse(Buffer.concat(chunks).toString('utf8'));
      if(req.url==='/envelopes'){broker.enqueue(value);res.writeHead(202).end('{"status":"QUEUED_NOT_DELIVERED"}');}
      else if(req.url==='/poll'){res.end(JSON.stringify({messages:broker.poll(value)}));}
      else {broker.acknowledge(value);res.end('{"status":"ACKNOWLEDGED"}');}
    } catch {res.writeHead(400).end('{"error":"request_rejected"}');}
  });
  server.requestTimeout=10000;server.headersTimeout=10000;server.maxConnections=8;
  return server;
}
if(process.argv[1] && import.meta.url===pathToFileURL(process.argv[1]).href) {
  if(!process.env.LEMBREI_PUBLIC_KEYS_FILE)throw new Error('Set LEMBREI_PUBLIC_KEYS_FILE to an owner-controlled JSON map of device IDs and PEM public keys.');
  const config=JSON.parse(await readFile(process.env.LEMBREI_PUBLIC_KEYS_FILE,'utf8'));
  const keys=new Map(Object.entries(config).map(([id,key])=>[id,createPublicKey(key)]));
  if(keys.size<1 || keys.size>4)throw new Error('Expected one to four registered public identities.');
  createBrokerServer(keys).listen(8787,'127.0.0.1');
}
