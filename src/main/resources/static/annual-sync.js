(() => {
  'use strict';
  const container=document.getElementById('annual-status-container');
  const button=document.getElementById('annual-start');
  const form=document.getElementById('annual-form');
  if(!container||!button||!form)return;
  const rangeForm=document.getElementById('jra-range-form');
  const rangeButton=document.getElementById('jra-range-start');
  const recentButton=document.getElementById('jra-recent-start');
  let submitted=false;
  const configured=container.dataset.configured==='true';
  form.addEventListener('submit',e=>{
    if(submitted){e.preventDefault();return;}
    const from=document.getElementById('annual-from-month');
    const to=document.getElementById('annual-to-month');
    if(from&&to&&Number(from.value)>Number(to.value)){
      e.preventDefault();
      to.setCustomValidity('終了月は開始月以降を指定してください。');
      to.reportValidity();
      return;
    }
    submitted=true;
    button.disabled=true;
    button.textContent='開始処理中…';
    if(rangeButton)rangeButton.disabled=true;
    if(recentButton)recentButton.disabled=true;
  });
  rangeForm?.addEventListener('submit',e=>{
    if(submitted){e.preventDefault();return;}
    const from=document.getElementById('jra-range-from');
    const through=document.getElementById('jra-range-through');
    if(Number(from.value)>Number(through.value)){
      e.preventDefault();through.setCustomValidity('終了年は開始年以降を指定してください。');through.reportValidity();return;
    }
    submitted=true;button.disabled=true;rangeButton.disabled=true;rangeButton.textContent='開始処理中…';
    if(recentButton)recentButton.disabled=true;
  });
  for(const id of ['jra-range-from','jra-range-through']) document.getElementById(id)?.addEventListener('change',()=>document.getElementById('jra-range-through')?.setCustomValidity(''));
  for(const id of ['annual-from-month','annual-to-month']) document.getElementById(id)?.addEventListener('change',()=>document.getElementById('annual-to-month')?.setCustomValidity(''));
  async function poll(){
    try{
      const res=await fetch(container.dataset.statusUrl,{cache:'no-store',headers:{Accept:'text/html'}});
      if(!res.ok)throw new Error('HTTP '+res.status);
      const html=await res.text();
      if(!submitted){
        if(container.innerHTML.trim()!==html.trim())container.innerHTML=html;
        const active=container.querySelector('.annual-status')?.dataset.active==='true';
        button.disabled=!configured||active;
        button.textContent=active?'年間取得実行中…':'指定期間を取得・更新';
        if(rangeButton){rangeButton.disabled=!configured||active;rangeButton.textContent=active?'取得実行中…':'複数年を連続取得・再開';}
        if(recentButton)recentButton.disabled=active;
      }
    }catch(e){/* Keep the last displayed status. Retry on the next poll. */}
    if(!submitted)setTimeout(poll,container.querySelector('.annual-status')?.dataset.active==='true'?1500:5000);
  }
  // Status only is replaced, never the rest of the dashboard.
  if(container.querySelector('.annual-status')?.dataset.active==='true')button.textContent='年間取得実行中…';
  setTimeout(poll,container.querySelector('.annual-status')?.dataset.active==='true'?1000:3000);
})();
