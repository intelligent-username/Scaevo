// Run with playwright-core on NODE_PATH and CHROME_PATH set to Chromium.
const { chromium } = require('playwright-core');
const assert = require('node:assert/strict');
const path = require('node:path');
const { mkdirSync } = require('node:fs');
const { pathToFileURL } = require('node:url');
const phase = process.argv[2] || 'verify';
const dir = path.join(require('node:os').tmpdir(), 'opencode', 'scaevo-widget', phase);
const pickerVariants={
  budget:[[200,180],[220,200],[320,250]],
  focus:[[220,250],[250,250],[320,300]],
  time_map:[[180,150],[250,150],[320,200]],
  opening:[[280,280],[280,280],[320,340]],
  weekly:[[300,300],[320,300],[400,360],[320,240,[1]]],
  usual:[[320,320],[320,320],[380,380]]
};
mkdirSync(dir, {recursive:true});

async function check(browser) {
  const page = await browser.newPage({viewport:{width:1440,height:1150},deviceScaleFactor:2,hasTouch:true});
  const errors = [];
  page.on('pageerror',e=>errors.push(e.message));
  page.on('console',m=>{if(m.type()==='error')errors.push(m.text())});
  page.setDefaultTimeout(5000);
  await page.goto(pathToFileURL(path.resolve(__dirname,'../notes/ui/scaevo-style-guide.html')).href);
  const open = async () => {
    await page.locator('nav [data-screen=Settings]').click();
    await page.locator('[data-demo-route=Widgets]').click();
  };
  await open();
  let card=page.locator('#screen .widget');
  const shot=name=>card.screenshot({path:path.join(dir,name+'.png'),animations:'disabled',omitBackground:true});
  for(const [i,size] of ['small','medium','large'].entries()){
    await page.locator(`[data-widget-size="${i}"]`).tap();
    await shot(size);
    const rows=await card.locator('.widget-row').count();
    console.log(size,rows,'rows');
    if(phase==='verify')assert.equal(rows,[0,2,4][i]);
  }
  await page.locator('[data-widget-size="1"]').tap();
  const time=()=>card.locator('small').innerText();
  const before=await time();
  const clockBefore=await page.evaluate(()=>fixtureClock);
  await card.locator('.widget-reload').tap();
  const after=await time();
  console.log('refresh',before,after);
  if(phase==='verify'){
    assert.notEqual(before,after,'refresh advances the snapshot timestamp');
    assert.equal(await page.evaluate(()=>fixtureClock),clockBefore+60000,'refresh advances the sample clock');
    assert.match(after,/As of .+ \d{1,2}:\d{2}/);
  }
  for(const route of ['Focus','Budgets','Home']){
    await card.locator(`[data-demo-route="${route}"]`).tap();
    const title=await page.locator('#screen .title h2').innerText();
    console.log('shortcut',route,title);
    if(phase==='verify')assert.equal(title,route);
    await open();
  }
  const results=await page.evaluate(()=>{
    const stage=$('#screen .widget-stage'),issues=[];
    const data=dayRows(0);
    const long=[{name:'An unusually long application label for a narrow widget',minutes:720},...data];
    const sizes=[[150,72],[170,104],[178,140],[210,168],[250,199],[250,200],[310,296],[430,350]];
    let cases=0;
    for(let p=0;p<palettes.length;p++)for(const bright of [false,true]){
      palette=p;light=bright;theme();
      for(const [w,h] of sizes)for(const scale of [1,1.3,2])for(const rows of [null,[],data,long]){
        stage.innerHTML=widgetCard(w,h,rows,widgetStamp(fixtureClock),scale);
        const widget=stage.querySelector('.widget');
        const box=widget.getBoundingClientRect();
        const buttons=[...widget.querySelectorAll('button')];
        const bars=[...widget.querySelectorAll('i')];
        const labels=[...widget.querySelectorAll('strong,footer span,.widget-row b')];
        const total=(rows||[]).reduce((n,a)=>n+a.minutes,0);
        const sorted=(rows||[]).slice().sort((a,b)=>b.minutes-a.minutes);
        const issue=widget.scrollHeight>h+1 || widget.scrollWidth>w+1 ? 'overflow':
          buttons.some(b=>b.offsetWidth<48||b.offsetHeight<48)?'touch':
          labels.some(l=>l.scrollWidth>l.clientWidth+1)?'label':
          bars.some((b,i)=>b.offsetHeight!==16||Math.abs(parseFloat(getComputedStyle(b,'::after').width)/b.clientWidth-sorted[i].minutes/total)>.002)?'share':
          [...widget.children].some(el=>el.getBoundingClientRect().top<box.top-1||el.getBoundingClientRect().bottom>box.bottom+1)?'clip':
          (widget.querySelector('footer')&&Math.abs(box.bottom-widget.querySelector('footer').getBoundingClientRect().bottom)>1)?'anchor':
          widget.querySelector('strong').textContent!==(rows?demoDuration(total):'Check access')?'total':null;
        if(issue)issues.push([issue,w,h,scale,rows?.length]);
        cases++;
      }
    }
    return {cases,observations:[...new Set(issues.map(JSON.stringify))]};
  });
  console.log(results,errors);
  if(phase==='verify'){assert.deepEqual(results.observations,[]);assert.deepEqual(errors,[])}
  const detail=await page.evaluate(()=>{
    palette=0;light=false;theme();
    const stage=$('#screen .widget-stage');
    stage.innerHTML=widgetCard(250,200,dayRows(0),widgetStamp(fixtureClock));
    const widget=stage.querySelector('.widget'),box=widget.getBoundingClientRect();
    const reload=widget.querySelector('.widget-reload'),rs=getComputedStyle(reload),rb=reload.getBoundingClientRect();
    return {
      colors:[...widget.querySelectorAll('i')].map(b=>getComputedStyle(b,'::after').backgroundColor),
      accent:getComputedStyle(widget).getPropertyValue('--accent'),
      percents:[...widget.querySelectorAll('em')].map(e=>e.textContent),
      anchor:box.bottom-widget.querySelector('footer').getBoundingClientRect().bottom,
      dateTop:widget.querySelector('header small').getBoundingClientRect().top-box.top,
      dateSize:getComputedStyle(widget.querySelector('header small')).fontSize,
      reload:[rs.paddingTop,rs.alignItems,rs.justifyContent,rb.top-box.top,box.right-rb.right]
    };
  });
  console.log('bars',detail.colors,'percentages',detail.percents,'footer offset',detail.anchor,
    'date',detail.dateTop.toFixed(1),detail.dateSize,'reload [padTop,align,justify,top,rightInset]',detail.reload);
  if(phase==='verify'){
    assert.ok(new Set(detail.colors).size>=2,'bars should use more than one color');
    assert.equal(detail.percents.length,2);
    assert.ok(Math.abs(detail.anchor)<1,'shortcuts should sit at the bottom');
    assert.ok(detail.dateTop>=6,'date should clear the rounded corner');
    assert.equal(detail.dateSize,'10px');
    assert.deepEqual(detail.reload,['4px','flex-start','flex-end',0,12]);
    assert.deepEqual(errors,[]);
  }
  await checkPickerFixtures(page);
  await page.evaluate(()=>{
    palette=0;light=false;theme();
    const rows=[{name:'Messages',minutes:87,category:'Social'},{name:'Spotify',minutes:45,category:'Video'},
      {name:'Chrome',minutes:24,category:'Web'},{name:'Maps',minutes:12,category:'Other'}];
    // The studio keeps its second stylesheet in the body, outside the phone.
    document.body.style.background='transparent';
    for(const el of document.body.children)if(el.tagName!=='STYLE')el.style.display='none';
    document.body.insertAdjacentHTML('beforeend',widgetCard(250,200,rows,widgetStamp(fixtureClock)));
  });
  card=page.locator('body > .widget');
  await page.mouse.move(1000,800);
  const geometry=await card.evaluate(el=>{
    const box=el.getBoundingClientRect();
    return [el.offsetWidth,el.offsetHeight,el.querySelector('i').offsetHeight,
      box.bottom-el.querySelector('footer').getBoundingClientRect().bottom,getComputedStyle(el).backgroundColor];
  });
  console.log('picker preview [width,height,bar,footer offset,color]',geometry);
  if(phase==='verify')assert.deepEqual(geometry,[250,200,16,0,'rgb(12, 27, 37)']);
  await shot('preview');
  if(phase==='generate')await card.screenshot({
    path:path.resolve(__dirname,'../app/src/main/res/drawable-nodpi/widget_preview.png'),
    animations:'disabled',omitBackground:true
  });
}

async function checkPickerFixtures(page) {
  const observations=await page.evaluate(sizes=>{
    const stage=document.createElement('div');
    document.body.append(stage);
    const issues=[];
    for(let p=0;p<palettes.length;p++)for(const bright of [false,true]){
      palette=p;light=bright;theme();
      for(const [type,variants] of Object.entries(sizes))for(const [width,height,scales=[1,2]] of variants)for(const scale of scales){
        stage.innerHTML=pickerFixture(type,width,height,scale);
        const fixture=stage.firstElementChild;
        const details=()=>{
          const rect=element=>{
            const r=element.getBoundingClientRect();
            return {x:r.x,y:r.y,width:r.width,height:r.height,
              scrollWidth:element.scrollWidth,scrollHeight:element.scrollHeight};
          };
          return {
            fixture:rect(fixture),
            children:[...fixture.children].map(element=>({class:element.className,...rect(element)})),
            refresh:rect(fixture.querySelector('[aria-label="Refresh"]')),
            stamp:rect(fixture.querySelector('.picker-stamp'))
          };
        };
        if(fixture.offsetWidth!==width||fixture.offsetHeight!==height||
          fixture.scrollWidth>width+1||fixture.scrollHeight>height+1)issues.push([type,width,height,p,bright,scale,details()]);
        if(type==='time_map'&&fixture.querySelectorAll('.picker-hours i').length!==24)issues.push(['hours']);
        if(type==='weekly'&&fixture.querySelectorAll('.picker-day').length!==7)issues.push(['days']);
        const stamp=fixture.querySelector('.picker-stamp'),refresh=fixture.querySelector('[aria-label="Refresh"]');
        const box=fixture.getBoundingClientRect(),sb=stamp.getBoundingClientRect(),rb=refresh.getBoundingClientRect();
        if(rb.width<48||rb.height<48||sb.bottom>box.bottom+1||sb.right>box.right+1||sb.left<box.left)
          issues.push(['controls',type,width,height,p,bright,scale,details()]);
        if(sb.top<rb.bottom&&sb.bottom>rb.top&&sb.left<rb.right&&sb.right>rb.left)
          issues.push(['overlap',type,width,height,p,bright,scale]);
        const head=fixture.querySelector('.picker-head').getBoundingClientRect();
        const title=fixture.querySelector('.picker-title').getBoundingClientRect();
        if(title.top<head.top-1||title.bottom>head.bottom+1||title.right>rb.left+1)
          issues.push(['header',type,width,height,p,bright,scale,details()]);
        const content=fixture.querySelector('.picker-value');
        if(content){
          const valueBox=content.getBoundingClientRect();
          if(valueBox.top<head.bottom-1||valueBox.bottom>sb.top+1||
            content.scrollWidth>content.clientWidth+1||content.scrollHeight>content.clientHeight+1)
            issues.push(['value',type,width,height,p,bright,scale,details()]);
        }
        const chartBox=fixture.querySelector('.picker-week')?.getBoundingClientRect();
        if(chartBox&&chartBox.height<=20*scale)
          issues.push(['chart-height',type,width,height,p,bright,scale,details()]);
        const inset=type==='time_map'?24:['focus','opening'].includes(type)?8:type==='budget'?12:16;
        if(Math.abs(box.right-sb.right-inset)>1)
          issues.push(['stamp',type,width,height]);
        if(type==='time_map'||type==='weekly'){
          const colors=palettes[p][bright?2:1].split(' ');
          const chart=getComputedStyle(fixture).getPropertyValue('--chart').trim().slice(1);
          const a=luminance(colors[0]),b=luminance(chart);
          if((Math.max(a,b)+.05)/(Math.min(a,b)+.05)<3)issues.push(['contrast',type,p,bright]);
        }
      }
    }
    stage.remove();
    palette=0;light=false;theme();
    return issues;
  },pickerVariants);
  if(phase==='verify')assert.deepEqual(observations,[],'picker fixture geometry');
  for(const [type,width,height] of [
    ['budget',220,200],['focus',250,250],['time_map',250,150],
    ['opening',280,280],['weekly',320,300],['usual',320,320]
  ]){
    await page.evaluate(({type,width,height})=>{
      document.querySelectorAll('.picker-capture').forEach(el=>el.remove());
      document.body.insertAdjacentHTML('beforeend',pickerFixture(type,width,height).replace('picker-fixture','picker-fixture picker-capture'));
    },{type,width,height});
    const fixture=page.locator('body > .picker-capture');
    const filename=type+'_widget_preview.png';
    await fixture.screenshot({path:path.join(dir,filename),animations:'disabled',omitBackground:true});
    if(phase==='generate')await fixture.screenshot({
      path:path.resolve(__dirname,'../app/src/main/res/drawable-nodpi',filename),
      animations:'disabled',omitBackground:true
    });
  }
  if(phase==='capture')await capturePickerVariants(page,[
    ['usage',[[160,72],[250,200],[310,296]]],...Object.entries(pickerVariants)
  ]);
  await page.locator('body > .picker-capture').evaluate(el=>el.remove());
}

async function capturePickerVariants(page,variants){
  for(let paletteIndex=0;paletteIndex<6;paletteIndex++)for(const bright of [false,true])
    for(const [type,sizes] of variants)for(const [width,height,scales=[1,2]] of sizes)for(const scale of scales){
      await page.evaluate(({paletteIndex,bright,type,width,height,scale})=>{
        palette=paletteIndex;light=bright;theme();
        document.querySelectorAll('.picker-capture').forEach(el=>el.remove());
        const fixture=type==='usage'?widgetCard(width,height,dayRows(0),widgetStamp(fixtureClock),scale)
          .replace('class="widget"','class="widget picker-capture"'):
          pickerFixture(type,width,height,scale).replace('picker-fixture','picker-fixture picker-capture');
        document.body.insertAdjacentHTML('beforeend',fixture);
      },{paletteIndex,bright,type,width,height,scale});
      await page.locator('body > .picker-capture').screenshot({
        path:path.join(dir,`${type}-${width}x${height}-${scale}x-p${paletteIndex}-${bright?'light':'dark'}.png`),
        animations:'disabled',omitBackground:true
      });
    }
}

(async()=>{
  const browser=await chromium.launch({executablePath:process.env.CHROME_PATH});
  try{await check(browser)}finally{await browser.close()}
})().catch(error=>{console.error(error);process.exitCode=1});
