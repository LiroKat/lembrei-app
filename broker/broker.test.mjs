import test from 'node:test';
import assert from 'node:assert/strict';
import { generateKeyPairSync, sign } from 'node:crypto';
import { Broker, signingBytes } from './broker.mjs';

const a=generateKeyPairSync('rsa',{modulusLength:2048});
const b=generateKeyPairSync('rsa',{modulusLength:2048});
function request(overrides={}) {
  const value={sender:'a',recipient:'b',id:crypto.randomUUID(),expiresAt:2000,payload:Buffer.from('opaque ciphertext').toString('base64'),...overrides};
  value.signature=sign('sha256',signingBytes(value),a.privateKey).toString('base64');return value;
}
test('stores only opaque envelopes until ttl and delivers to registered recipient',()=>{
  let now=1000;const broker=new Broker(new Map([['a',a.publicKey],['b',b.publicKey]]),()=>now);
  assert.equal(broker.enqueue(request()),'QUEUED');
  assert.equal(broker.pending('b').length,1);
  now=2001;assert.equal(broker.pending('b').length,0);
});
test('rejects forged, expired, unknown and replay envelopes',()=>{
  const broker=new Broker(new Map([['a',a.publicKey],['b',b.publicKey]]),()=>1000);
  const message=request();broker.enqueue(message);
  assert.throws(()=>broker.enqueue(message),/replay/);
  assert.throws(()=>broker.enqueue(request({expiresAt:900})),/expired/);
  assert.throws(()=>broker.enqueue({...request(),payload:'changed'}),/signature/);
  assert.throws(()=>broker.enqueue(request({recipient:'unknown'})),/identity/);
});
test('bounded queue rejects overload instead of pretending delivery',()=>{
  const broker=new Broker(new Map([['a',a.publicKey],['b',b.publicKey]]),()=>1000);
  for(let i=0;i<20;i++)broker.enqueue(request());
  assert.throws(()=>broker.enqueue(request()),/capacity/);
});
