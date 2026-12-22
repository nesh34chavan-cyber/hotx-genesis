const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const { pathToFileURL } = require('node:url');
const path = require('node:path');
(async () => {
  const browser = await chromium.launch({headless:true});
  try {
    const page = await browser.newPage();
    let chain = 'hotx-dev-1', blockHeight = '12', requests = [], txBytes = 'AA==', txCode = 0, blockTx = 'AA==';
    const hash = require('node:crypto').createHash('sha256').update(Buffer.from('AA==','base64')).digest('hex').toUpperCase();
    await page.route('https://rpc.example.test/**', async route => {
      const u = new URL(route.request().url());
      requests.push(u.pathname + u.search);
      const result = u.pathname === '/status'
        ? {node_info:{network:chain},sync_info:{latest_block_height:'12',latest_block_hash:'ABC',catching_up:false}}
        : u.pathname === '/tx' ? {hash,height:'12',index:0,tx:txBytes,tx_result:{code:txCode}} : {block_id:{hash:'ABC'},block:{header:{chain_id:chain,height:blockHeight,time:'2026-01-01T00:00:00Z',app_hash:'DEF'},data:{txs:[blockTx]}}};
      await route.fulfill({json:{result},headers:{'access-control-allow-origin':'*'}});
    });
    await page.goto(pathToFileURL(path.join(__dirname,'index.html')).href);
    const rpc = page.locator('#rpc'), out = page.locator('#out');
    async function check(button, expected) {
      await page.locator(button).click();
      await page.waitForFunction(s => document.querySelector('#out').textContent.includes(s), expected);
    }
    await rpc.fill('https://rpc.example.test');
    await check('#load','"height": "12"');
    assert.equal(JSON.parse(await out.textContent()).chain,'hotx-dev-1');
    await page.locator('#height').fill('12');
    await check('#block','"transactions": 1');
    assert.ok(requests.includes('/block?height=12'));
    await page.locator('#txhash').fill(hash.toLowerCase());
    await check('#txlookup','"execution": "success"');
    assert.ok(requests.includes('/tx?hash=0x'+hash));
    txCode=7;
    await check('#txlookup','"execution": "failed"');
    txCode=0; txBytes='AQ==';
    await check('#txlookup','Transaction not reconciled with block');
    blockTx='AQ==';
    await check('#txlookup','Transaction digest mismatch');
    txBytes='AA=='; blockTx='AA==';
    await page.locator('#txhash').fill('invalid');
    await check('#txlookup','Invalid transaction hash');
    blockHeight='13';
    await check('#block','Unexpected block identity');
    chain='wrong-chain';
    await check('#load','Unexpected chain ID');
    chain='hotx-dev-1';
    await page.locator('#height').fill('0');
    await check('#block','Invalid block height');
    const count=requests.length;
    await rpc.fill('https://user:pass@rpc.example.test');
    await check('#load','without credentials');
    assert.equal(requests.length,count);
    await rpc.fill('http://rpc.example.test');
    await check('#block','without credentials');
    assert.equal(requests.length,count);
    console.log('PASS explorer browser RPC fixture and input guards');
  } finally { await browser.close(); }
})().catch(e=>{console.error(e);process.exitCode=1;});
