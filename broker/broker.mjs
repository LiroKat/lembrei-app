import { verify } from 'node:crypto';
export const signingBytes = value => Buffer.from(JSON.stringify([value.sender,value.recipient,value.id,value.expiresAt,value.payload]));
export class Broker {
  constructor(keys,clock=Date.now) {this.keys=keys;this.clock=clock;this.messages=new Map();this.seen=new Map();}
  prune() {
    const now=this.clock();
    for(const [id,expiry] of this.seen)if(expiry<=now)this.seen.delete(id);
    for(const [id,msg] of this.messages)if(msg.expiresAt<=now)this.messages.delete(id);
  }
  authenticate(value) {
    this.prune();
    if(!value || !this.keys.has(value.sender) || !this.keys.has(value.recipient))throw new Error('identity');
    if(typeof value.id!=='string' || !/^[a-zA-Z0-9-]{1,80}$/.test(value.id))throw new Error('id');
    if(!Number.isSafeInteger(value.expiresAt) || value.expiresAt<=this.clock() || value.expiresAt>this.clock()+300000)throw new Error('expired');
    if(typeof value.payload!=='string' || value.payload.length>131072 || typeof value.signature!=='string' || value.signature.length>2048)throw new Error('size');
    if(!verify('sha256',signingBytes(value),this.keys.get(value.sender),Buffer.from(value.signature,'base64')))throw new Error('signature');
    const nonce=value.sender+':'+value.id;
    if(this.seen.has(nonce))throw new Error('replay');
    if(this.seen.size>=2000)throw new Error('capacity');
    this.seen.set(nonce,value.expiresAt);
  }
  enqueue(value) {
    this.authenticate(value);
    if(this.pending(value.recipient).length>=20 || this.messages.size>=80)throw new Error('capacity');
    this.messages.set(value.sender+':'+value.id,{...value});return 'QUEUED';
  }
  pending(recipient) {this.prune();return [...this.messages.values()].filter(m=>m.recipient===recipient);}
  poll(value) {this.authenticate(value);if(value.recipient!==value.sender || value.payload!=='POLL')throw new Error('scope');return this.pending(value.sender);}
  acknowledge(value) {
    this.authenticate(value);
    const message=this.messages.get(value.payload);
    if(!message || message.recipient!==value.sender || value.recipient!==value.sender)throw new Error('scope');
    this.messages.delete(value.payload);
  }
}
