(() => {
  'use strict';
  const modal=document.getElementById('horse-history-modal');
  const content=document.getElementById('horse-history-body');
  if(!modal||!content||typeof modal.showModal!=='function')return;
  let activeRequest,trigger;
  document.getElementById('horse-history-close').addEventListener('click',()=>modal.close());
  modal.addEventListener('click',e=>{if(e.target===modal)modal.close();});
  modal.addEventListener('close',()=>{
    activeRequest?.abort();activeRequest=null;content.replaceChildren();
    document.body.classList.remove('race-modal-open');trigger?.focus({preventScroll:true});
  });
  document.addEventListener('click',async e=>{
    const link=e.target.closest('.horse-history-link');
    if(!link||e.defaultPrevented||e.button!==0||e.ctrlKey||e.metaKey||e.shiftKey||e.altKey)return;
    e.preventDefault();activeRequest?.abort();trigger=link;
    const request=new AbortController();activeRequest=request;
    content.textContent='出走履歴を読み込み中…';
    if(!modal.open)modal.showModal();
    document.body.classList.add('race-modal-open');
    const url=new URL(link.href);url.searchParams.set('fragment','true');
    try{
      const response=await fetch(url,{signal:request.signal,headers:{Accept:'text/html'}});
      if(!response.ok)throw Error('HTTP '+response.status);
      const html=await response.text();
      if(activeRequest!==request||!modal.open)return;
      content.innerHTML=html;content.scrollTop=0;
    }catch(error){
      if(request.signal.aborted||activeRequest!==request)return;
      content.textContent='履歴を取得できませんでした。';
      const fallback=document.createElement('a');fallback.href=link.href;fallback.textContent='詳細ページを開く';content.append(fallback);
    }
  });
})();
