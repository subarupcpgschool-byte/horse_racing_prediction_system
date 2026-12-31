(() => {
    const mode=document.getElementById('mode');
    if(!mode)return;
    const http=document.getElementById('http-fields'),file=document.getElementById('file-fields');
    function change(){
        document.getElementById('jra-fields').hidden=mode.value!=='jra';
        http.hidden=mode.value!=='http';
        file.hidden=mode.value!=='file';
        document.getElementById('base-url').required=mode.value==='http';
        document.getElementById('base-url').disabled=mode.value!=='http';
        document.getElementById('directory').required=mode.value==='file';
        document.getElementById('directory').disabled=mode.value!=='file';
    }
    mode.addEventListener('change',change);change();
})();
