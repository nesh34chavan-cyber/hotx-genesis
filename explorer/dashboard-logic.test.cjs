const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const { webcrypto, createHash } = require('node:crypto');
const path = require('node:path');
const A = 'cosmos12hgn0my7qzz05r8yd4mqzy4vljkhycd4dw8s2t';
const D = 'cosmos1fd6tuw9pl3wtsscww0u3ekszc7vnca6c0k8gtv';
const raw = Buffer.from('synthetic receipt');
const HASH = createHash('sha256').update(raw).digest('hex').toUpperCase();
const tx = raw.toString('base64');
const html = fs.readFileSync(path.join(__dirname, 'dashboard.html'), 'utf8');

class Element {
  constructor() {
    this.textContent = ''; this.value = ''; this.disabled = false; this.children = [];
    this.classList = {toggle(){}, remove(){}};
  }
  append(...items){ this.children.push(...items); }
  replaceChildren(){ this.children = []; }
  scrollIntoView(){}
}
const nodes = Object.fromEntries([...html.matchAll(/id="([^"]+)"/g)].map(m=>[m[1],new Element()]));
let invalidHistory = false;
const block = {block_id:{hash:'F'.repeat(64)},block:{header:{chain_id:'hotx-dev-1',height:'10788'},data:{txs:[tx]}}};
async function fetchMock(url) {
  let data;
  if(url==='/status')data={result:{node_info:{network:'hotx-dev-1'},sync_info:{latest_block_height:'13073',catching_up:false}}};
  else if(url==='/block?height=10788')data={result:block};
  else if(url==='/tx?hash=0x'+HASH)data={result:{hash:HASH,height:'10788',index:0,tx,tx_result:{code:0}}};
  else if(url==='/api/balance?address='+A)data={chain:'hotx-dev-1',address:A,denom:'uhotx',amount:'9000',height:'13073'};
  else if(url==='/api/history?address='+A)data=invalidHistory?{error:'Index unavailable'}:
    {chain:'hotx-dev-1',address:A,snapshot_height:'13073',truncated:true,transfers:[
      {hash:HASH,direction:'sent',amount:'1000',denom:'uhotx',height:'10788',sender:A,recipient:D}]};
  else throw Error('Unexpected route '+url);
  return {ok:!data.error,status:data.error?502:200,json:async()=>data};
}
(async()=>{
  vm.runInNewContext(html.match(/<script>([\s\S]*?)<\/script>/)[1],{
    document:{getElementById:id=>nodes[id],createElement:()=>new Element(),hidden:false},
    fetch:fetchMock,crypto:webcrypto,AbortSignal,atob,setInterval:()=>{},console
  });
  // Initial network refresh, followed by explicit user refresh after microtasks.
  await new Promise(resolve=>setImmediate(resolve));
  assert.equal(nodes.heightMetric.textContent,'13073');
  nodes.address.value=A;
  await nodes.loadWallet.onclick();
  assert.equal(nodes.balance.textContent,'9000 uHOTX');
  assert.match(nodes.historyStatus.textContent,/Limited/);
  assert.equal(nodes.history.children.length,1);
  nodes.txHash.value=HASH;
  await nodes.txBtn.onclick();
  assert.equal(JSON.parse(nodes.txResult.textContent).execution,'success');
  nodes.blockHeight.value='10788';
  await nodes.blockBtn.onclick();
  assert.equal(JSON.parse(nodes.blockResult.textContent).height,'10788');
  invalidHistory=true;
  await nodes.loadWallet.onclick();
  assert.equal(nodes.history.children.length,0);
  assert.match(nodes.historyStatus.textContent,/Index unavailable/);
  nodes.address.value='invalid';
  await nodes.loadWallet.onclick();
  assert.equal(nodes.balance.textContent,'—');
  console.log('PASS DASHBOARD LOGIC WITH MOCK DOM AND RPC (not a browser test)');
})().catch(err=>{console.error(err);process.exitCode=1});
