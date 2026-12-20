import {readFileSync} from 'node:fs';
import {webcrypto,createHash} from 'node:crypto';
import vm from 'node:vm';
import assert from 'node:assert/strict';
import test from 'node:test';
const source=readFileSync(new URL('./index.html',import.meta.url),'utf8').match(/<script>([\s\S]*?)<\/script>/)[1];
const status={node_info:{network:'hotx-dev-1'},sync_info:{latest_block_height:'7',latest_block_hash:'abc',catching_up:false}};
const block={block:{header:{chain_id:'hotx-dev-1',height:'7',time:'2026-12-17',app_hash:'def'},data:{txs:[]}},block_id:{hash:'abc'}};
function harness(url='https://example.test',height='',responses=[{result:status},{result:block}]){
 const nodes={rpc:{value:url},height:{value:height},out:{},load:{},block:{},txhash:{value:''},txlookup:{}},calls=[];
 vm.runInNewContext(source,{document:{getElementById:id=>nodes[id]},URL,AbortSignal,crypto:webcrypto,atob,fetch:async(u,opts)=>{calls.push({url:String(u),opts});return {ok:true,json:async()=>responses.shift()}}});
 return {nodes,calls};
}
test('status uses safe fetch options',async()=>{const {nodes,calls}=harness();await nodes.load.onclick();assert.equal(JSON.parse(nodes.out.textContent).height,'7');assert.equal(calls[0].opts.credentials,'omit');assert.equal(calls[0].opts.redirect,'error');});
test('credentials and insecure remote RPC rejected',async()=>{for(const url of ['https://user:pass@example.test','http://example.test']){const {nodes,calls}=harness(url);await nodes.load.onclick();await nodes.block.onclick();assert.equal(calls.length,0);assert.match(nodes.out.textContent,/failed/);}});
test('wrong chain and RPC error rejected',async()=>{for(const response of [{result:{node_info:{network:'other'}}},{error:{code:-1}}]){const {nodes}=harness(undefined,'',[response]);await nodes.load.onclick();assert.match(nodes.out.textContent,/failed/);}});
test('block identity and height query',async()=>{const {nodes,calls}=harness(undefined,'7');await nodes.block.onclick();assert.equal(JSON.parse(nodes.out.textContent).height,'7');assert.equal(calls[1].url,'https://example.test/block?height=7');});
test('invalid or mismatched height rejected',async()=>{for(const height of ['0','-1','8']){const {nodes}=harness(undefined,height);await nodes.block.onclick();assert.match(nodes.out.textContent,/failed/);}});

test('wrong block chain rejected even after valid status',async()=>{const bad={...block,block:{...block.block,header:{...block.block.header,chain_id:'other'}}};const {nodes}=harness(undefined,'7',[{result:status},{result:bad}]);await nodes.block.onclick();assert.match(nodes.out.textContent,/Unexpected block identity/);});
test('RPC error during block retrieval fails closed',async()=>{const {nodes}=harness(undefined,'7',[{result:status},{error:{code:-1}}]);await nodes.block.onclick();assert.match(nodes.out.textContent,/RPC error/);});
test('invalid heights never trigger block request',async()=>{for(const h of ['01','1e2','7&height=8','12345678901234567890']){const {nodes,calls}=harness(undefined,h);await nodes.block.onclick();assert.equal(calls.length,1);assert.match(nodes.out.textContent,/Invalid block height/);}});
test('local HTTP RPC allowed but remote HTTP blocked',async()=>{for(const url of ['http://localhost:26657','http://127.0.0.1:26657']){const {nodes,calls}=harness(url);await nodes.load.onclick();assert.equal(calls.length,1);assert.equal(JSON.parse(nodes.out.textContent).chain,'hotx-dev-1');}});

test('latest block hash must agree with status at the same height',async()=>{const bad={...block,block_id:{hash:'wrong'}};const {nodes}=harness(undefined,'',[{result:status},{result:bad}]);await nodes.block.onclick();assert.match(nodes.out.textContent,/Unexpected block identity/);});
test('latest block with malformed height is rejected',async()=>{const bad={...block,block:{...block.block,header:{...block.block.header,height:'0'}}};const {nodes}=harness(undefined,'',[{result:status},{result:bad}]);await nodes.block.onclick();assert.match(nodes.out.textContent,/Unexpected block identity/);});

const txBytes=Buffer.from('private fixture');
const txHash=createHash('sha256').update(txBytes).digest('hex').toUpperCase();
const tx={hash:txHash,height:'7',index:0,tx_result:{code:0},tx:txBytes.toString('base64')};
const txBlock={...block,block:{...block.block,data:{txs:[tx.tx]}}};
test('transaction lookup reconciles bytes and execution status',async()=>{
 for(const code of [0,7]){
  const {nodes,calls}=harness(undefined,'',[{result:status},{result:{...tx,tx_result:{code}}},{result:txBlock}]);
  nodes.txhash.value='0x'+txHash.toLowerCase();await nodes.txlookup.onclick();
  const result=JSON.parse(nodes.out.textContent);assert.equal(result.hash,txHash);assert.equal(result.code,code);assert.equal(result.execution,code===0?'success':'failed');
  assert.equal(calls[1].url,'https://example.test/tx?hash=0x'+txHash);
 }
});
test('invalid transaction hash makes no RPC requests',async()=>{
 const {nodes,calls}=harness();nodes.txhash.value='invalid';await nodes.txlookup.onclick();assert.equal(calls.length,0);assert.match(nodes.out.textContent,/Invalid transaction hash/);
});
test('transaction bytes must match block and requested digest',async()=>{
 for(const [t,b,error] of [[tx,block,/not reconciled/],[{...tx,tx:'YQ=='},{...txBlock,block:{...txBlock.block,data:{txs:['YQ==']}}},/digest mismatch/]]){
  const {nodes}=harness(undefined,'',[{result:status},{result:t},{result:b}]);nodes.txhash.value=txHash;await nodes.txlookup.onclick();assert.match(nodes.out.textContent,error);
 }
});
