// Local UI smoke test using a synthetic server-rendered fragment.
// Install Playwright separately, set CHROMIUM_PATH for an existing browser,
// then run: node tests/race-popover-smoke.cjs
const {chromium}=require('playwright');
const assert=require('node:assert/strict');
const path=require('node:path');
const assets=path.resolve(__dirname,'../src/main/resources/static');
const fragment=`<section class="race-detail-content">
<table class="race-detail-table" data-race-sort-table>
<thead><tr><th aria-sort="ascending"><button class="sort-column" data-sort="number">馬番 <span>▲</span></button></th>
<th aria-sort="none"><button class="sort-column" data-sort="score">参考スコア <span>↕</span></button></th>
<th aria-sort="none"><button class="sort-column" data-sort="speed">最高時速 <span>↕</span></button></th>
<th aria-sort="none"><button class="sort-column" data-sort="averageSpeed">平均時速 <span>↕</span></button></th>
<th aria-sort="none"><button class="sort-column" data-sort="prediction">予想順位 <span>↕</span></button></th>
<th aria-sort="none"><button class="sort-column" data-sort="odds">オッズ <span>↕</span></button></th><th>馬の期待値</th><th>騎手の期待値</th><th>過去走数</th></tr></thead>
<tbody><tr data-number="1" data-score="284.44" data-finish="1" data-speed="61.02" data-average-speed="60.51" data-prediction="1" data-odds="10.2"><td>1</td>
<td class="reference-score-cell"><span class="score">284.44</span><small class="score-formula"><span>(馬 90.33 × 3.0)</span><span>＋ (騎手 12.00 × 1.4 × 0.80)</span></small></td>
<td><button class="race-history-trigger race-score-trigger" data-popover-label="馬の期待値の内訳">90.33</button><template class="race-history-template"><strong>馬Aの期待値</strong><dl class="score-breakdown"><div><dt>年齢点</dt><dd>25点</dd></div><div><dt>参考スコアへの加算</dt><dd>271.00点</dd></div></dl></template></td>
<td><button class="race-history-trigger race-score-trigger" data-popover-label="騎手の期待値の内訳">12.00点</button><template class="race-history-template"><strong>騎手Aの期待値</strong><dl class="score-breakdown"><div><dt>過去出馬数</dt><dd>10走</dd></div><div><dt>騎手期待値</dt><dd>120.00点</dd></div></dl></template></td>
<td><button class="race-history-trigger">3走</button><template class="race-history-template"><strong>過去走履歴</strong><table><tr><td>2026-01-01</td><td>1</td></tr></table></template></td></tr>
<tr data-number="2" data-score="50" data-finish="2" data-speed="59.1" data-average-speed="58.00" data-prediction="2" data-odds="2.5"><td>2</td><td>50.00</td><td>20</td><td>—</td><td>0走</td></tr></tbody></table></section>`;
(async()=>{
 const browser=await chromium.launch({headless:true,...(process.env.CHROMIUM_PATH?{executablePath:process.env.CHROMIUM_PATH}:{}),args:['--no-sandbox']});
 try{
  const page=await browser.newPage({viewport:{width:1000,height:700}});
  await page.setContent(fragment);
  await page.addStyleTag({path:path.join(assets,'app.css')});
  await page.addScriptTag({path:path.join(assets,'race-detail.js')});
  const pop=page.locator('.race-history-popover');
  await page.getByRole('button',{name:'90.33',exact:true}).hover();
  await pop.getByText('25点',{exact:true}).waitFor();
  assert.equal(await pop.getAttribute('aria-label'),'馬の期待値の内訳');
  await page.getByRole('button',{name:'12.00点',exact:true}).hover();
  await pop.getByText('120.00点',{exact:true}).waitFor();
  assert.equal(await pop.getAttribute('aria-label'),'騎手の期待値の内訳');
  await page.getByRole('button',{name:'3走',exact:true}).hover();
  await pop.getByText('2026-01-01',{exact:true}).waitFor();
  await page.keyboard.press('Escape');
  assert.equal(await pop.count(),0);
  await page.getByRole('button',{name:'参考スコア'}).click();
  assert.equal(await page.locator('tbody > tr').first().getAttribute('data-number'),'2');
  await page.getByRole('button',{name:'参考スコア'}).click();
  assert.equal(await page.locator('tbody > tr').first().getAttribute('data-number'),'1');
  for(const [title,first,second] of [['最高時速','2','1'],['平均時速','2','1'],['予想順位','1','2'],['オッズ','2','1']]){
    await page.getByRole('button',{name:title}).click();
    assert.equal(await page.locator('tbody > tr').first().getAttribute('data-number'),first);
    await page.getByRole('button',{name:title}).click();
    assert.equal(await page.locator('tbody > tr').first().getAttribute('data-number'),second);
  }
  console.log('PASS: hover, history, Escape, sorting');
  const mobile=await browser.newPage({viewport:{width:390,height:650},isMobile:true,hasTouch:true});
  await mobile.route('https://fixture.test/**',route=>route.fulfill({
    contentType:'text/html; charset=utf-8',
    headers:{'access-control-allow-origin':'*'},body:fragment
  }));
  await mobile.setContent('<meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><a class="race-detail-link" href="https://fixture.test/race/test/1">詳細</a><dialog id="race-modal" class="race-modal"><div class="race-modal-bar"><button class="race-modal-close">閉じる</button></div><div id="race-modal-body" class="race-modal-body"></div></dialog>');
  await mobile.addStyleTag({path:path.join(assets,'app.css')});
  await mobile.addScriptTag({path:path.join(assets,'race-detail.js')});
  await mobile.getByRole('link',{name:'詳細'}).tap();
  const horse=mobile.getByRole('button',{name:'90.33',exact:true});
  await horse.tap();
  const modalPop=mobile.locator('dialog .race-score-popover');
  await modalPop.getByText('25点',{exact:true}).waitFor();
  const r=await modalPop.boundingBox();
  assert(r.x>=0&&r.y>=0&&r.x+r.width<=391&&r.y+r.height<=651);
  await mobile.getByRole('button',{name:'閉じる'}).tap();
  assert.equal(await modalPop.count(),0);
  console.log('PASS: touch, asynchronous modal, viewport placement, cleanup');
 }finally{await browser.close();}
})().catch(e=>{console.error(e);process.exitCode=1;});
