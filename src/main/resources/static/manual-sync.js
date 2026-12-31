(() => {
  'use strict';
  const form=document.getElementById('manual-sync-form');
  const button=document.getElementById('manual-sync-start');
  const status=document.getElementById('manual-sync-status');
  if(!form||!button||!status)return;
  let submitted=false;
  let wasRunning=status.dataset.running==='true';
  form.addEventListener('submit',e=>{
    if(submitted||wasRunning){e.preventDefault();return;}
    submitted=true;button.disabled=true;button.textContent='開始処理中…';
  });
  async function poll(){
    if(submitted)return;
    try{
      const response=await fetch(status.dataset.statusUrl,{cache:'no-store',headers:{Accept:'application/json'}});
      if(!response.ok)throw Error('HTTP '+response.status);
      const data=await response.json();
      if(submitted)return;
      status.textContent=data.message;
      button.disabled=data.running;
      button.textContent=data.running?'一括更新中…':'自動更新を今すぐ一括実行';
      if(wasRunning&&!data.running){location.reload();return;}
      wasRunning=data.running;
    }catch(e){/* keep last status, retry */}
    setTimeout(poll,3000);
  }
  setTimeout(poll,1500);
})();
