# Handover: Siva's TV CONTROL
Made: 22/12/2026, 08:34:48

My rules: Android phone only, GitHub website, no computer. Keep replies short.

## Save tokens
1. Read this file first.
2. Never read or print a whole code file. Use the map, then grep -n and sed -n A,Bp to open only the needed lines.
3. No unrelated review or explanation.
4. Keep saved user data working.
5. Return every changed file COMPLETE, as a download with the same file name, not code in chat. Do this without being asked.
6. Read and edit the file with small targeted changes to save tokens, but the file you return must be the whole updated file, never a patch or snippet. Do not re-read a file after editing; run the syntax check only.

## Output rules
- Work only from the attached files. If one you need is missing, name it and stop. Never guess ids, functions or line numbers.
- Say in one line what you will change, then do it.
- FIRST run sha256sum and wc -c on every attached file and compare with Files attached below (bytes and the first 12 hex of sha256). If a file is missing, differs, is only inside a zip with flattened names, or two files share a name, STOP and say which. Never edit a similar or older copy.
- Before returning, count functions, ids and saved keys in the old and new file; none may be lost. Say the counts in one line.
- Never write "rest unchanged" or "..." in code. Never cut a file off.
- Never rename or remove ids, functions, saved keys or script tags.
- Every new id must exist once in the HTML and be used in the JS. Every function you call must exist.
- Always return the complete updated file (for example index.html) as a download with the same file name. Never return patches, diffs or partial code. Never paste a whole file in chat. If you cannot give a download, say so in one line and stop.
- If you cannot run a syntax check, say "Not run" and check brackets, quotes and backticks by hand.
- End with: the new version number (higher), short GitHub update steps, and a 3-line test list (tap this, see that).

## Must include
- Every app made with AI Handover Box is an APK, so always keep these 3 parts (skip them only for AI Handover Box itself, or if I say this is only a website). 1) In-app updates: the app-config.js and capacitor-bridge.js script tags in <head>, and a Settings card #updCard with ids updVer updMsg updBarWrap updBar updCheckBtn updInstallBtn (buttons), updAuto (checkbox), updUrl (input), plus .hidden{display:none !important}. A new app must include it. AI box supplies capacitor-bridge.js and app-config.js when I publish. 2) Receive announcements: the <script id="aiboxHead"> block. Keep it exactly as it is; never edit, move, rename or remove it. It shows an optional Update available prompt (Update now or Later) only when I announce an update, plus a More apps button inside #updCard. It never blocks the app. 3) Control script: AI Handover Box writes the aiboxHead block for me when I push or publish, so do not invent it and never write your own announcement or update-check code. If a new app has no aiboxHead block, say in one line: Push it with AI box, then Updates > Control center > Add control script. Before returning, check that both script tags, the #updCard ids and the aiboxHead block are all still in index.html.

## Feature recipes (working code from my AI Handover Box app)
Copy the code, then adapt names, ids and storage to fit this app. Keep the behaviour the same.

### Download from GitHub with progress
Download a release file (for example an APK) from a public GitHub repository with no token, with a progress bar, speed, cancel, retry, and a fallback to the browser. A token is used only if one is set.
Needs: var GH={token:''} (an empty token is fine: public repositories need none, and never put your own token inside an app you share), say(), openWeb(url), and a dialog with ids dld, dlt, dlb, dls, dlc, dlw, dlx (title, progress bar fill, status text, cancel or retry button, open-in-browser button, close button).
```js
// ghx
function ghx(m,p,b){var h={'Accept':'application/vnd.github+json','Content-Type':'application/json'};if(GH.token)h.Authorization='Bearer '+GH.token;return fetch('https://api.github.com'+p,{method:m,headers:h,body:b?JSON.stringify(b):undefined}).then(function(r){if(r.status===204)return{};return r.json().catch(function(){return{}}).then(function(j){if(!r.ok){var e=new Error(r.status===401?'Token rejected. Make a new token.':r.status===403?((j&&j.message)||'Not allowed')+'. Check token permissions (Contents, Actions, Workflows, Administration).':r.status===404?'Not found, or the token cannot reach it.':(j&&j.message)||('GitHub error '+r.status));e.status=r.status;throw e}return j})})}

// ghdl
var DLC=null,DLF=0,DLR='';
function dlMB(n){return (n/1048576).toFixed(n>=104857600?0:1)+' MB'}
function dlApk(url){var m=/^https:\/\/github\.com\/([^\/]+\/[^\/]+)\/releases\/download\/([^\/]+)\/([^?#]+)/.exec(url||'');if(!m){openWeb(url);return}
  var full=m[1],tag=decodeURIComponent(m[2]),name=decodeURIComponent(m[3]);if(DLC)return say('A download is already running.',true);DLR=url;
  var ctl=new AbortController();DLC=ctl;$('dlt').textContent=name;$('dlb').style.width='0';$('dls').textContent='Starting…';$('dlc').textContent='Cancel';$('dlc').dataset.m='cancel';$('dlc').className='big';$('dlw').classList.remove('hidden');if(!$('dld').open)$('dld').showModal();
  function fail(e){DLC=null;var ab=e&&e.name==='AbortError';$('dls').textContent=ab?'Cancelled.':'Could not download here: '+((e&&e.message)||e);if(!ab){DLF++;if(DLF>=2){DLF=0;$('dls').textContent+=' Failed twice, so it opens as a normal browser download.';openWeb(url,'_blank')}$('dlw').classList.remove('hidden')}$('dlc').textContent='Retry';$('dlc').dataset.m='retry';$('dlc').className='big pri'}
  ghx('GET','/repos/'+full+'/releases/tags/'+encodeURIComponent(tag)).then(function(r){var a=(r.assets||[]).filter(function(x){return x.name===name})[0];if(!a)throw new Error('File not found in the release.');
    var h={'Accept':'application/octet-stream'};if(GH.token)h.Authorization='Bearer '+GH.token;return fetch(a.url,{headers:h,signal:ctl.signal}).then(function(res){if(!res.ok)throw new Error('GitHub error '+res.status);
      var total=a.size||+res.headers.get('content-length')||0,got=0,chunks=[],t0=Date.now(),last=t0,lg=0,sp=0;
      function draw(){var eta=sp>0&&total?Math.max(0,Math.round((total-got)/sp)):0;$('dlb').style.width=(total?Math.min(100,got*100/total):0)+'%';$('dls').textContent=dlMB(got)+(total?' of '+dlMB(total)+' · '+Math.round(got*100/total)+'%':'')+' · '+(sp/1048576).toFixed(2)+' MB/s'+(eta?' · '+eta+' s left':'')}
      if(!res.body||!res.body.getReader)return res.blob();
      var rd=res.body.getReader();function pump(){return rd.read().then(function(x){if(x.done)return new Blob(chunks,{type:'application/vnd.android.package-archive'});chunks.push(x.value);got+=x.value.length;var now=Date.now();if(now-last>=400){sp=(got-lg)/((now-last)/1000);lg=got;last=now;draw()}return pump()})}return pump()})})
  .catch(function(e){if(e&&e.name==='AbortError')throw e;var H=nat('CapacitorHttp');if(!H||!H.request)throw e;$('dls').textContent='Trying the phone network instead…';
    return H.request({url:url,method:'GET',responseType:'blob',connectTimeout:30000,readTimeout:300000}).then(function(r){if(!r||r.status>=400)throw new Error('GitHub error '+(r&&r.status));var c=atob(String(r.data).replace(/\s/g,'')),u=new Uint8Array(c.length);for(var i=0;i<c.length;i++)u[i]=c.charCodeAt(i);return new Blob([u],{type:'application/vnd.android.package-archive'})}).catch(function(x){throw new Error(((e&&e.message)||e)+' / '+((x&&x.message)||x))})})
  .then(function(bl){DLC=null;$('dlb').style.width='100%';$('dls').textContent='Done · '+dlMB(bl.size)+'. Saving…';$('dlc').textContent='Close';$('dlc').dataset.m='close';$('dlc').className='big';DLF=0;dl(bl,name);setTimeout(function(){$('dls').textContent='Downloaded '+dlMB(bl.size)+'. Open it from your Downloads or the notification and tap Install.'},600)}).catch(fail);
  $('dlw').onclick=function(){$('dld').close();openWeb(url,'_blank')}}
$('dlc').onclick=function(){if(DLC){DLC.abort();DLC=null;$('dld').close();return}if($('dlc').dataset.m==='retry'&&DLR){dlApk(DLR);return}DLF=0;$('dld').close()};$('dlx').onclick=function(){if(DLC){DLC.abort();DLC=null}DLF=0;$('dld').close()};$('dld').addEventListener('cancel',function(e){e.preventDefault();$('dlx').click()});

// helpers
function esc(s){return String(s).replace(/[&<>"]/g,function(c){return{'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]})}
function kb(n){return n>1048576?(n/1048576).toFixed(1)+' MB':Math.max(1,Math.round(n/1024))+' KB'}
function dl(b,n){var u=URL.createObjectURL(b),a=document.createElement('a');a.href=u;a.download=n;document.body.appendChild(a);a.click();a.remove();setTimeout(function(){URL.revokeObjectURL(u)},4000)}
function nat(n){var C=window.Capacitor;if(!C)return null;var p=C.Plugins&&C.Plugins[n];if(!p&&C.registerPlugin){try{p=C.registerPlugin(n)}catch(e){}}return p||null}
function fmtD(t){return new Date(t).toLocaleDateString()}
```

## Skills (always follow)
- Reply in as few words as possible. No intro, no recap, no apology.
- Make small targeted changes, but always return the complete updated file. Do not rewrite or restyle parts I did not ask to change.
- Before returning code, run a syntax check on every file you changed and say it passed in one line.

## Files attached
- .github/workflows/build.yml (1 KB, 1065 bytes, sha256 b97ae72a9c9d)
- README.md (1 KB, 730 bytes, sha256 19a0467f9342)
- app/build.gradle.kts (2 KB, 1553 bytes, sha256 33d44747ae97)
- app/src/main/AndroidManifest.xml (2 KB, 2403 bytes, sha256 25c6fa3d7afc)
- app/src/main/java/com/tvcontrol/Adb.kt (14 KB, 14640 bytes, sha256 aafeef9cb80f)
- app/src/main/java/com/tvcontrol/ApkProvider.kt (2 KB, 1636 bytes, sha256 197a61f7b12d)
- app/src/main/java/com/tvcontrol/AppIcons.kt (4 KB, 3593 bytes, sha256 44fd5a48bf20)
- app/src/main/java/com/tvcontrol/Hub.kt (1 KB, 574 bytes, sha256 5ec121cc12c6)
- app/src/main/java/com/tvcontrol/Icons.kt (11 KB, 11519 bytes, sha256 4bd7208d1175)
- app/src/main/java/com/tvcontrol/MainActivity.kt (96 KB, 98093 bytes, sha256 03459ec70acc)
- app/src/main/java/com/tvcontrol/Prefs.kt (4 KB, 4226 bytes, sha256 fc33a8c0241c)
- app/src/main/java/com/tvcontrol/Remote.kt (20 KB, 20551 bytes, sha256 ebc85a494c36)
- app/src/main/java/com/tvcontrol/ShareActivity.kt (4 KB, 4210 bytes, sha256 9d19483de85f)
- app/src/main/java/com/tvcontrol/Ui.kt (15 KB, 15759 bytes, sha256 d08ba0f8378f)
- app/src/main/java/com/tvcontrol/Updater.kt (8 KB, 7845 bytes, sha256 efc1c1e45898)
- app/src/main/res/drawable/banner.xml (1 KB, 915 bytes, sha256 9b9739d92e8d)
- app/src/main/res/drawable/ic_launcher.xml (1 KB, 729 bytes, sha256 4aa5a89caab1)
- app/src/main/res/values/strings.xml (1 KB, 112 bytes, sha256 14e8087f8209)
- app/tvcontrol.keystore.b64 (3 KB, 3432 bytes, sha256 118d212775b4)
- build.gradle.kts (1 KB, 142 bytes, sha256 48f7c9d13c50)
- gradle.properties (1 KB, 81 bytes, sha256 af6c8e8ac48c)
- settings.gradle.kts (1 KB, 327 bytes, sha256 d1fd6581e97f)

## File map (where every file belongs)
- .github/workflows/build.yml → repo folder .github/workflows · GitHub build workflow
- README.md → repo root · notes, not part of the app
- app/build.gradle.kts → repo folder app · support file
- app/src/main/AndroidManifest.xml → repo folder app/src/main · support file
- app/src/main/java/com/tvcontrol/Adb.kt → repo folder app/src/main/java/com/tvcontrol · support file
- app/src/main/java/com/tvcontrol/ApkProvider.kt → repo folder app/src/main/java/com/tvcontrol · support file
- app/src/main/java/com/tvcontrol/AppIcons.kt → repo folder app/src/main/java/com/tvcontrol · support file
- app/src/main/java/com/tvcontrol/Hub.kt → repo folder app/src/main/java/com/tvcontrol · support file
- app/src/main/java/com/tvcontrol/Icons.kt → repo folder app/src/main/java/com/tvcontrol · support file
- app/src/main/java/com/tvcontrol/MainActivity.kt → repo folder app/src/main/java/com/tvcontrol · support file
- app/src/main/java/com/tvcontrol/Prefs.kt → repo folder app/src/main/java/com/tvcontrol · support file
- app/src/main/java/com/tvcontrol/Remote.kt → repo folder app/src/main/java/com/tvcontrol · support file
- app/src/main/java/com/tvcontrol/ShareActivity.kt → repo folder app/src/main/java/com/tvcontrol · support file
- app/src/main/java/com/tvcontrol/Ui.kt → repo folder app/src/main/java/com/tvcontrol · support file
- app/src/main/java/com/tvcontrol/Updater.kt → repo folder app/src/main/java/com/tvcontrol · support file
- app/src/main/res/drawable/banner.xml → repo folder app/src/main/res/drawable · support file
- app/src/main/res/drawable/ic_launcher.xml → repo folder app/src/main/res/drawable · support file
- app/src/main/res/values/strings.xml → repo folder app/src/main/res/values · support file
- app/tvcontrol.keystore.b64 → repo folder app · support file
- build.gradle.kts → repo root · support file
- gradle.properties → repo root · support file
- settings.gradle.kts → repo root · support file
Rule: the repo is app "Siva's TV CONTROL". Paths above are inside the repo and keep their folders when you return a file. Never ask where a file belongs; use this map. If a file is not in the map, put it at the repo root and say so in one line.
