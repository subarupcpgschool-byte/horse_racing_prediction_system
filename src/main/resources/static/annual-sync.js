(() => {
  'use strict';
  const container=document.getElementById('annual-status-container');
  const button=document.getElementById('annual-start');
  const form=document.getElementById('annual-form');
  if(!container||!button||!form)return;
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
  });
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
      }
    }catch(e){/* Keep the last displayed status. Retry on the next poll. */}
    if(!submitted)setTimeout(poll,5000);
  }
  // Status only is replaced, never the rest of the dashboard.
  if(container.querySelector('.annual-status')?.dataset.active==='true')button.textContent='年間取得実行中…';
  setTimeout(poll,3000);
})();
