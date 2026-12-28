// Run with Node and playwright-core on NODE_PATH. Screenshots go outside the workspace.
const { chromium } = require('playwright-core');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { mkdirSync } = require('node:fs');
const assert = require('node:assert/strict');
const url = pathToFileURL(path.resolve(__dirname, '../notes/ui/scaevo-style-guide.html')).href;
const phase = process.argv[2] || 'verify';
const output = path.join(require('node:os').tmpdir(), 'opencode', 'scaevo-graph-lab', phase);
mkdirSync(output, { recursive: true });

async function run(browser) {
  const page = await browser.newPage({ viewport: { width: 1440, height: 1200 }, hasTouch: true });
  page.setDefaultTimeout(4500);
  const errors = [];
  page.on('pageerror', e => errors.push(e.message));
  page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
  const click = s => page.locator(s).click();
  const tab = name => click(`#preview nav [data-screen="${name}"]`);
  const shot = (name, selector = '#preview .phone') => page.locator(selector).screenshot({
    path: path.join(output, name + '.png'), animations: 'disabled'
  });
  await page.goto(url);
  console.log('Chromium', browser.version(), output);
  const mode = async i => {
    await tab('Settings');
    await page.selectOption('#preview #graph', { index: i });
    await tab('Home');
    await page.evaluate(() => document.getAnimations().forEach(a => a.finish()));
  };
  const tip = () => page.evaluate(() => document.querySelector('#preview [role=tooltip]:not([hidden])')?.innerText ?? null);
  const box = async selector => {
    const el = page.locator(selector).first();
    await el.scrollIntoViewIfNeeded();
    return el.boundingBox();
  };
  for (const [i, name] of ['bars', 'ring', 'ribbon'].entries()) {
    await mode(i);
    const selector = ['#preview .plot', '#preview .ring', '#preview .ribbon-row'][i];
    const b = await box(selector);
    const move = f => page.mouse.move(b.x + b.width * f, b.y + b.height * (i === 1 ? .5 : .72));
    await move(i === 1 ? .91 : .27);
    const hover = await tip();
    await page.mouse.down();
    const press = await tip();
    await move(i === 1 ? .09 : .74);
    const drag = await tip();
    await shot(name);
    await page.mouse.up();
    const release = await tip();
    console.log(name, { width: Math.round(b.width), height: b.height, hover, press, drag, release });
    if (phase === 'verify') {
      assert.ok(hover && press && drag && press !== drag);
      assert.equal(release, null);
    }
    const slider = page.locator(selector).first();
    await slider.press('Home');
    await slider.press('ArrowRight');
    console.log('keyboard', await slider.getAttribute('aria-valuetext'));
    if (phase === 'verify') assert.equal(await slider.getAttribute('aria-valuenow'), '2');
    if (i !== 1) await click('#preview [data-full]');
    const area = await box(selector);
    const touch = await page.context().newCDPSession(page);
    const send = (type, f, dy=0) => touch.send('Input.dispatchTouchEvent', {type, touchPoints: f == null ? [] :
      [{x:area.x+area.width*f, y:area.y+area.height*.5+dy}]});
    await send('touchStart',i===1 ? .91 : .01);
    const first = await tip();
    await send('touchMove',i===1 ? .09 : .97);
    const last = await tip();
    await send('touchCancel');
    console.log('touch scrub', first, last, 'cancel', await tip());
    if (phase === 'verify') {
      if (i===1) {
        assert.match(first,/Social/);
        assert.match(last,/Work/);
      } else {
        assert.match(first, /^00:00 · 0m/);
        assert.match(last, /^19:00/);
      }
      assert.equal(await tip(), null);
      assert.equal(await page.evaluate(()=>anchorDay),0);
    }
    const beforeScroll=await page.locator('#preview #screen').evaluate(el=>el.scrollTop);
    await send('touchStart',.9);
    await send('touchMove',.9,-36);
    await send('touchMove',.9,-80);
    await send('touchEnd');
    await touch.detach();
    const delta=await page.locator('#preview #screen').evaluate(el=>el.scrollTop)-beforeScroll;
    console.log('vertical scroll',delta);
    if(phase==='verify') assert.equal(await tip(), null);
    if (i===1) {
      await click('#preview [data-slice="5"]');
      console.log('small slice', await page.locator('#preview .ring output').innerText());
      if (phase === 'verify') assert.match(await page.locator('#preview .ring output').innerText(), /Other/);
    }
    const widths = await page.evaluate(() => {
      const readings = [];
      for (const width of [280,320,390,600]) for(const font of [16,32]) {
        document.documentElement.style.fontSize = font+'px';
        $('#deviceWidth').value = width; fitDevice();
        const chart = $('#preview .viz');
        const overflow = chart.scrollWidth - chart.clientWidth;
        const ticks = [...(chart.querySelector('.ticks')?.querySelectorAll('span') || [])].filter(t=>t.offsetWidth);
        readings.push([width,font,overflow,ticks.length]);
      }
      document.documentElement.style.fontSize = ''; $('#deviceWidth').value=390; fitDevice();
      return readings;
    });
    console.log('layout [width,font,overflow,ticks]', widths);
    if (phase === 'verify') assert.ok(widths.every(row=>row[2]<=1 && (i===1||row[3]>=2)));
    await page.evaluate(()=>{demoScenario='missing';showWeek=true;render();$('#screen').scrollTop=0});
    await shot(name+'-week');
    if(phase==='verify') assert.match(await page.locator('#preview .viz').innerText(),/Missing: Tue/);
    if(i!==1) {
      await slider.press('End');
      await slider.press('ArrowLeft');
      console.log('missing', await slider.getAttribute('aria-valuetext'));
      if(phase==='verify') assert.match(await slider.getAttribute('aria-valuetext'), /Missing/);
    }
    await page.evaluate(()=>{demoScenario='empty';showWeek=false;render()});
    if(phase==='verify') assert.match(await page.locator('#preview #screen').innerText(), /No tracked usage/);
    await page.evaluate(()=>{demoScenario='missing';anchorDay=-1;render()});
    if(phase==='verify') assert.match(await page.locator('#preview #screen').innerText(), /Usage is missing/);
    const history = await page.evaluate(()=>{
      demoScenario='normal';anchorDay=-7;showWeek=true;demoMotion=true;light=false;theme();render();
      const chart=$('#preview .viz');
      const checks=[];
      for(const width of [280,320,390,600]) for(const font of [16,32]){
        $('#deviceWidth').value=width;fitDevice();document.documentElement.style.fontSize=font+'px';
        const rects=els=>[...els].filter(el=>el.offsetWidth).map(el=>el.getBoundingClientRect());
        const ticks=rects(chart.querySelector('.ticks')?.children||[]);
        const overlaps=ticks.some((t,j)=>j>0&&t.left<ticks[j-1].right);
        const legend=[...chart.querySelectorAll('.legend button')].some(button=>{
          const [name,time,percent]=rects(button.querySelectorAll('span,b,small'));
          return name.right>percent.left || (time.top<name.bottom && time.left<name.right);
        });
        checks.push({width,font,overlaps,legend,overflow:chart.scrollWidth-chart.clientWidth});
      }
      $('#deviceWidth').value=280;fitDevice();chart.scrollIntoView({block:'start'});
      return checks;
    });
    await shot(name+'-large-week');
    console.log(name,'historical layout observations',history.filter(c=>c.overlaps||c.legend||c.overflow>1));
    if(phase==='verify') assert.ok(history.every(c=>!c.overlaps&&!c.legend&&c.overflow<=1));
    const stats = await page.evaluate(()=>{
      document.documentElement.style.fontSize='';$('#deviceWidth').value=390;fitDevice();
      const results=[];
      for(let p=0;p<palettes.length;p++) for(const bright of [true,false]){
        palette=p;light=bright;theme();demoScenario='over';anchorDay=0;showWeek=false;render();
        const chart=$('#preview .viz'),s=chart.querySelector('[role=slider]');
        results.push([getComputedStyle(document.body).backgroundColor,s.getAttribute('aria-valuetext'),
          chart.scrollWidth-chart.clientWidth]);
      }
      $('#screen').scrollTop=0;
      return results;
    });
    await shot(name+'-dark');
    const data = await page.evaluate(()=>{
      let matched=0;
      for(const scenario of ['normal','missing','empty','over']) for(const week of [true,false]){
        demoScenario=scenario;
        for(const offset of [0,-1,-7,-30]){
          const source=mergedRows(periodOffsets(offset,week)),bins=chartBins(offset,week);
          if(source.every((a,j)=>a.minutes===sum(bins.map(b=>b.rows?.[j]?.minutes||0))))matched++;
        }
      }
      return matched;
    });
    console.log(name,'palette variants',new Set(stats.map(s=>s[0])).size,'matching totals',data);
    if(phase==='verify'){
      assert.equal(data,32);
      assert.equal(new Set(stats.map(s=>s[0])).size,12);
      assert.ok(stats.every(s=>s[1]===stats[0][1] && s[2]<=1));
      assert.ok(delta>0);
    }
    if(i===1) {
      const tiny=await page.evaluate(()=>{
        const label='Long category name for testing narrow screens and large text';
        categoryNames.push(label);
        const [a,b]=fixtureApps;
        demoAssignments[b.id]=label;
        importedDays[dateKey(demoDate(0))]=[{id:a.id,minutes:240,opens:4},{id:b.id,minutes:1,opens:1}];
        demoScenario='normal';anchorDay=0;showWeek=false;render();
        $('#preview [data-slice="1"]').click();
        return [$('#preview .ring output').textContent,$('#preview .viz').scrollWidth-$('#preview .viz').clientWidth];
      });
      console.log('tiny slice',tiny);
      await shot('tiny-ring');
      if(phase==='verify'){
        assert.match(tiny[0],/Long category.*<1%1m/);
        assert.equal(tiny[1],0);
      }
      await page.evaluate(()=>{
        delete importedDays[dateKey(demoDate(0))];
        categoryNames.pop();
        demoAssignments[fixtureApps[1].id]=fixtureApps[1].category;
      });
    }
    await page.evaluate(()=>{
      palette=0;light=true;demoMotion=false;demoScenario='normal';theme();render();
    });
  }
  await tab('Budgets');
  await click('#preview [data-budget="0"]');
  await click('#preview #demoSchedule');
  const subsets=await page.evaluate(()=>{
    const days=[...document.querySelectorAll('[data-schedule-day]')];
    const target=$('#scheduleTarget');
    target.value='Gmail';target.dispatchEvent(new Event('input'));
    const observations=[];
    for(let mask=0;mask<128;mask++) {
      const expected=[];
      days.forEach((button,i)=>{
        const active=!!(mask & (1<<i));
        if(active)expected.push(i+1);
        if(active!==(button.getAttribute('aria-pressed')==='true'))button.click();
      });
      const picked=days.filter(b=>b.getAttribute('aria-pressed')==='true').map(b=>+b.dataset.scheduleDay);
      const text=$('#scheduleSummary').textContent;
      if(String(picked)!==String(expected)||$('#ok').disabled!==(mask===0)||
        !text.includes(mask?daySummary(expected):'Select a start day'))observations.push(mask);
    }
    $('.day-sets button').click();target.value='';target.dispatchEvent(new Event('input'));
    return observations;
  });
  console.log('weekday mask mismatches',subsets);
  if(phase==='verify') assert.deepEqual(subsets,[]);
  const highlighted = () => page.locator('dialog [data-schedule-day][aria-pressed=true]').allTextContents();
  if (phase==='verify') {
    assert.deepEqual(await highlighted(),['Mon','Tue','Wed','Thu','Fri']);
    assert.ok(await page.isDisabled('#ok'));
  }
  await page.selectOption('#scheduleTarget', {label:'Gmail'});
  await page.fill('#scheduleStart','22:00');
  await page.fill('#scheduleEnd','07:00');
  await click('.day-sets button:nth-child(2)');
  await click('[data-schedule-day="7"]');
  const picked = await highlighted();
  console.log('Highlighted',picked);
  if (phase==='verify') {
    assert.deepEqual(picked,['Sat']);
    assert.match(await page.locator('#scheduleSummary').innerText(),/Gmail.*Sat.*9h.*next day/);
  }
  await shot('schedule', 'dialog');
  await page.setViewportSize({width:320,height:640});
  const narrow=await page.evaluate(()=>{
    const dialog=$('dialog');
    const sizes=[16,32].map(font=>{
      document.documentElement.style.fontSize=font+'px';
      return [dialog.scrollWidth-dialog.clientWidth,
        Math.min(...[...dialog.querySelectorAll('button')].map(b=>b.offsetHeight))];
    });
    document.documentElement.style.fontSize='';
    return sizes;
  });
  console.log('schedule narrow [overflow,min button height]',narrow);
  if(phase==='verify') assert.ok(narrow.every(([extra,height])=>extra<=1&&height>=48));
  await page.setViewportSize({width:1440,height:1200});
  console.log('Schedule preview',await page.locator('#scheduleSummary').innerText());
  await click('#ok');
  const sample = await page.evaluate(()=>{
    const r=demoSchedules[0];
    return [[19,21,59],[19,22,0],[20,6,59],[20,7,0],[20,22,0]].map(([d,h,m])=>
      Boolean(scheduledEnd(r,new Date(2026,11,d,h,m))));
  });
  console.log('Saturday overnight [before,start,last minute,end,Sunday night]',sample);
  if (phase==='verify') {
    assert.deepEqual(sample,[false,true,true,false,false]);
    assert.deepEqual(await page.evaluate(()=>demoSchedules[0].days.map(d=>weekDays[d-1])),picked);
  }
  await click('#preview [data-edit-schedule="0"]');
  if (phase==='verify') {
    assert.deepEqual(await highlighted(),picked);
    assert.ok(await page.isDisabled('#ok'));
  }
  await click('[data-schedule-day="6"]');
  console.log('no days', await page.locator('#scheduleSummary').innerText(),await page.isDisabled('#ok'));
  if(phase==='verify') assert.ok(await page.isDisabled('#ok'));
  await click('#cancel');
  await click('#preview #demoSchedule');
  await click('.day-sets button:nth-child(3)');
  if(phase==='verify') assert.equal((await highlighted()).length,7);
  await click('.day-sets button:first-child');
  await page.selectOption('#scheduleTarget',{label:'Work'});
  await page.fill('#scheduleEnd','09:00');
  console.log('equal times', await page.locator('#scheduleSummary').innerText());
  if (phase==='verify') assert.match(await page.locator('#scheduleSummary').innerText(),/24 hours.*next day/);
  await click('#ok');
  await shot('schedule-list');
  const boundaries=await page.evaluate(()=>{
    const rule=demoSchedules[1];
    return [[18,9,0],[19,8,59],[19,9,0]].map(([d,h,m])=>!!scheduledEnd(rule,new Date(2026,11,d,h,m)));
  });
  if(phase==='verify') assert.deepEqual(boundaries,[true,true,false]);
  await click('#preview [data-remove-schedule="1"]');
  await click('#cancel');
  if(phase==='verify') assert.equal(await page.locator('#preview .schedule').count(),2);
  await click('#preview [data-remove-schedule="1"]');
  await click('#ok');
  if(phase==='verify') assert.equal(await page.locator('#preview .schedule').count(),1);
  await click('#preview [data-edit-schedule="0"]');
  await page.fill('#scheduleEnd','08:30');
  await click('#ok');
  console.log('edited',await page.locator('#preview .schedule').innerText());
  if(phase==='verify') assert.match(await page.locator('#preview .schedule').innerText(),/08:30/);
  await click('#preview #demoSchedule');
  await page.selectOption('#scheduleTarget',{label:'Gmail'});
  await page.fill('#scheduleStart','21:30');
  await page.fill('#scheduleEnd','23:00');
  await click('.day-sets button:nth-child(3)');
  await click('#ok');
  const gate=await page.evaluate(()=>{
    const before=fixtureClock;
    const gmail=fixtureApps.find(a=>a.name==='Gmail');
    const output=[new Date(2026,11,19,21,45),new Date(2026,11,19,22,30),new Date(2026,11,20,8,30)].map(t=>{
      fixtureClock=+t;return sampleGate(gmail);
    });
    fixtureClock=before;
    return [output,[sampleTime(+new Date(2026,11,19,23)),sampleTime(+new Date(2026,11,20,8,30))]];
  });
  console.log('overlap',gate[0]);
  if(phase==='verify'){
    assert.deepEqual(gate[0].slice(0,2),gate[1].map(end=>'Scheduled block until '+end));
    assert.doesNotMatch(gate[0][2],/Scheduled block/);
  }
  await tab('Focus');
  await click('#preview #bankStart');
  await page.evaluate(()=>{advanceSample(30);render()});
  await shot('focus');
  console.log('Running Focus controls', await page.locator('#preview .phone button:visible').allTextContents());
  if(phase==='verify') {
    assert.deepEqual(await page.locator('#preview .phone button:visible').allTextContents(),['']);
    assert.equal(await page.locator('#preview #bankPause').getAttribute('aria-label'),'Pause focus timer');
    assert.match(await page.locator('#preview #bankTimer').innerText(),/^00:30:/);
  }
  await click('#preview #bankPause');
  await click('#preview #bankStart');
  await click('#preview #bankPause');
  await click('#preview #bankSwitch');
  await click('#preview #bankStart');
  await page.evaluate(()=>{advanceSample(12);render()});
  console.log('Relax',await page.locator('#preview #bankTimer').innerText());
  if(phase==='verify') {
    assert.equal(await page.locator('#preview .deep').count(),0);
    assert.match(await page.locator('#preview #bankBalance').innerText(),/^Elapsed for 00:12:[0-5]\d$/);
    assert.ok(await page.evaluate(()=>demoBank.balance>17.9&&demoBank.balance<18.1));
  }
  console.log('Browser diagnostics:', errors);
  if (phase === 'verify') assert.deepEqual(errors, []);
}

(async () => {
  const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH });
  try { await run(browser); } finally { await browser.close(); }
})().catch(e => { console.error(e); process.exitCode = 1; });
