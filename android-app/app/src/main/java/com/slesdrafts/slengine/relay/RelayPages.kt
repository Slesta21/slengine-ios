package com.slesdrafts.slengine.relay

/**
 * Pages of the Wi-Fi relay, copied from `WiFiStreamRelayServer.swift` (only "iPad" -> "Handy").
 * The PC never has to show the phone's IP: `/obs` and the `.bat` app window have no address bar, and
 * `Slengine-Live.html` is a downloaded local file whose tab shows only its file name.
 */
internal object RelayPages {
    val MANIFEST: String = "{\"name\":\"Slengine Live Stream\",\"short_name\":\"Slengine\",\"start_url\":\"/\",\"display\":\"standalone\",\"background_color\":\"#000000\",\"theme_color\":\"#000000\"}"

    fun viewer(): String = VIEWER

    fun obs(): String = OBS

    fun standaloneZeroIpHtml(host: String): String = STANDALONE.replace("__BASE__", "http://" + host)

    /** 1-click Windows launcher: Chrome / Edge / Brave in `--app=` mode (no address bar, no IP). */
    fun windowsLauncherBat(host: String): String = BAT_LINES.joinToString("\r\n") { it.replace("__HOST__", host) }

    private val BAT_LINES = listOf(
        "@echo off",
        "set \"URL=http://__HOST__/obs\"",
        "if exist \"%ProgramFiles%\\Google\\Chrome\\Application\\chrome.exe\" (",
        "  start \"\" \"%ProgramFiles%\\Google\\Chrome\\Application\\chrome.exe\" --app=\"%URL%\" --window-size=1280,860",
        "  exit /b 0",
        ")",
        "if exist \"%ProgramFiles(x86)%\\Google\\Chrome\\Application\\chrome.exe\" (",
        "  start \"\" \"%ProgramFiles(x86)%\\Google\\Chrome\\Application\\chrome.exe\" --app=\"%URL%\" --window-size=1280,860",
        "  exit /b 0",
        ")",
        "if exist \"%LocalAppData%\\Google\\Chrome\\Application\\chrome.exe\" (",
        "  start \"\" \"%LocalAppData%\\Google\\Chrome\\Application\\chrome.exe\" --app=\"%URL%\" --window-size=1280,860",
        "  exit /b 0",
        ")",
        "if exist \"%ProgramFiles(x86)%\\Microsoft\\Edge\\Application\\msedge.exe\" (",
        "  start \"\" \"%ProgramFiles(x86)%\\Microsoft\\Edge\\Application\\msedge.exe\" --app=\"%URL%\" --window-size=1280,860",
        "  exit /b 0",
        ")",
        "if exist \"%ProgramFiles%\\Microsoft\\Edge\\Application\\msedge.exe\" (",
        "  start \"\" \"%ProgramFiles%\\Microsoft\\Edge\\Application\\msedge.exe\" --app=\"%URL%\" --window-size=1280,860",
        "  exit /b 0",
        ")",
        "if exist \"%LocalAppData%\\BraveSoftware\\Brave-Browser\\Application\\brave.exe\" (",
        "  start \"\" \"%LocalAppData%\\BraveSoftware\\Brave-Browser\\Application\\brave.exe\" --app=\"%URL%\" --window-size=1280,860",
        "  exit /b 0",
        ")",
        "start \"\" \"%URL%\"",
        "",
    )

    private val STANDALONE: String = """
<!doctype html>
<html lang="de">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>Slengine Live</title>
  <style>
    * { box-sizing: border-box; margin: 0; padding: 0; }
    html, body { width: 100%; height: 100%; background: #000; color: #fafafa; font-family: -apple-system, BlinkMacSystemFont, Inter, sans-serif; overflow: hidden; }
    #wrap { position: relative; width: 100vw; height: 100vh; display: flex; align-items: center; justify-content: center; background: #000; cursor: pointer; }
    :fullscreen #wrap { cursor: none; }
    #feed { width: 100%; height: 100%; object-fit: contain; display: none; background: #000; }
    #feed.live { display: block; }
    #wait { position: absolute; inset: 0; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 10px; background: #000; text-align: center; padding: 24px; }
    #wait.hidden { display: none; }
    .badge { background: #0c0c0c; color: #3ecf8e; border: 1px solid rgba(62,207,142,0.45); border-radius: 999px; padding: 6px 14px; font-size: 12px; font-weight: 800; letter-spacing: 0.06em; }
    .title { font-size: 19px; font-weight: 800; color: #fafafa; }
    .sub { font-size: 13px; color: #a1a1aa; max-width: 420px; line-height: 1.5; }
  </style>
</head>
<body>
  <div id="wrap" ondblclick="toggleFS()">
    <img id="feed" alt="Slengine Live" />
    <div id="wait">
      <div class="badge">SLENGINE · LIVE</div>
      <div class="title">Warte auf Handy-Stream …</div>
      <div class="sub">Doppelklick oder F für Vollbild · Keine IP in der Adressleiste.</div>
    </div>
  </div>
  <script>
    const BASE = '__BASE__';
    const img = document.getElementById('feed');
    const wait = document.getElementById('wait');
    let attached = false;
    function toggleFS() {
      if (!document.fullscreenElement) document.documentElement.requestFullscreen?.();
      else document.exitFullscreen?.();
    }
    window.addEventListener('keydown', (e) => { if (e.key === 'f' || e.key === 'F') toggleFS(); });
    img.onload = () => { img.classList.add('live'); wait.classList.add('hidden'); };
    img.onerror = () => {
      attached = false;
      img.classList.remove('live');
      wait.classList.remove('hidden');
      img.removeAttribute('src');
    };
    async function poll() {
      try {
        const r = await fetch(BASE + '/status?t=' + Date.now(), { cache: 'no-store' });
        const j = await r.json();
        if (j.live) {
          if (!attached) { attached = true; img.src = BASE + '/stream?t=' + Date.now(); }
        } else if (attached) {
          attached = false; img.classList.remove('live'); wait.classList.remove('hidden'); img.removeAttribute('src');
        }
      } catch (e) {
        if (!attached) { attached = true; img.src = BASE + '/stream?t=' + Date.now(); }
      }
    }
    poll();
    setInterval(poll, 1000);
  </script>
</body>
</html>
"""

    private val OBS: String = """
<!doctype html>
<html lang="de">
<head>
  <meta charset="utf-8" />
  <title>Slengine Live</title>
  <style>
    * { box-sizing: border-box; margin: 0; padding: 0; }
    html, body { width: 100%; height: 100%; background: #000; color: #fafafa; font-family: -apple-system, BlinkMacSystemFont, Inter, sans-serif; overflow: hidden; }
    #wrap { position: relative; width: 100vw; height: 100vh; display: flex; align-items: center; justify-content: center; background: #000; }
    #f { width: 100vw; height: 100vh; object-fit: contain; display: none; }
    #f.live { display: block; }
    #wait { position: absolute; inset: 0; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 10px; text-align: center; padding: 20px; }
    #wait.hidden { display: none; }
    .badge { background: #0c0c0c; color: #3ecf8e; border: 1px solid rgba(62,207,142,0.45); border-radius: 999px; padding: 5px 12px; font-size: 11px; font-weight: 800; letter-spacing: 0.06em; }
    .sub { font-size: 13px; color: #71717a; }
  </style>
</head>
<body>
  <div id="wrap" ondblclick="toggleFS()">
    <img id="f" alt="Slengine Live" />
    <div id="wait">
      <div class="badge">SLENGINE · LIVE</div>
      <div class="sub">Warte auf Handy-Bildschirmübertragung …</div>
    </div>
  </div>
  <script>
    const f = document.getElementById('f');
    const wait = document.getElementById('wait');
    let attached = false;
    function toggleFS() {
      if (!document.fullscreenElement) document.documentElement.requestFullscreen?.();
      else document.exitFullscreen?.();
    }
    window.addEventListener('keydown', (e) => { if (e.key === 'f' || e.key === 'F') toggleFS(); });
    f.onload = () => { f.classList.add('live'); wait.classList.add('hidden'); };
    f.onerror = () => { attached = false; f.classList.remove('live'); wait.classList.remove('hidden'); f.removeAttribute('src'); };
    async function poll() {
      try {
        const r = await fetch('/status?t=' + Date.now(), { cache: 'no-store' });
        const j = await r.json();
        if (j.live) {
          if (!attached) { attached = true; f.src = '/stream?t=' + Date.now(); }
        } else if (attached) {
          attached = false; f.classList.remove('live'); wait.classList.remove('hidden'); f.removeAttribute('src');
        }
      } catch (e) {}
    }
    poll();
    setInterval(poll, 1000);
  </script>
</body>
</html>
"""

    private val VIEWER: String = """
<!doctype html>
<html lang="de">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <link rel="manifest" href="/manifest.webmanifest" />
  <title>Slengine · Brawl Stars Live</title>
  <style>
    * { box-sizing: border-box; margin: 0; padding: 0; }
    html, body { width: 100%; height: 100%; background: #000; color: #fafafa; font-family: -apple-system, BlinkMacSystemFont, Inter, sans-serif; overflow: hidden; }
    #wrap { position: relative; width: 100vw; height: 100vh; display: flex; align-items: center; justify-content: center; background: #000; cursor: pointer; }
    :fullscreen #wrap { cursor: none; }
    #feed { width: 100%; height: 100%; object-fit: contain; display: none; background: #000; }
    #feed.fill { object-fit: cover; }
    #feed.live { display: block; }
    #wait { position: absolute; inset: 0; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 12px; background: #000; text-align: center; padding: 24px; }
    #wait.hidden { display: none; }
    .badge { background: #0c0c0c; color: #3ecf8e; border: 1px solid rgba(62,207,142,0.45); border-radius: 999px; padding: 6px 14px; font-size: 12px; font-weight: 800; letter-spacing: 0.06em; }
    .title { font-size: 20px; font-weight: 800; color: #fafafa; }
    .sub { font-size: 14px; color: #a1a1aa; max-width: 480px; line-height: 1.5; }
    .tip { font-size: 12px; color: #71717a; max-width: 500px; margin-top: 4px; line-height: 1.45; }
    #bar { position: fixed; top: 12px; right: 12px; display: flex; gap: 8px; opacity: 0.16; transition: opacity 0.2s; z-index: 10; }
    #bar:hover { opacity: 1; }
    button, .btn { background: #fafafa; color: #000; border: 0; border-radius: 8px; padding: 8px 14px; font-weight: 700; font-size: 13px; cursor: pointer; text-decoration: none; display: inline-flex; align-items: center; justify-content: center; }
    .pill { background: #0c0c0c; color: #3ecf8e; border: 1px solid rgba(62,207,142,0.45); border-radius: 8px; padding: 8px 12px; font-size: 12px; font-weight: 700; font-variant-numeric: tabular-nums; }
    #actionRow { position: fixed; bottom: 20px; left: 50%; transform: translateX(-50%); display: flex; flex-wrap: wrap; justify-content: center; gap: 10px; z-index: 20; width: max-content; max-width: 94vw; transition: opacity 0.25s; }
    #actionRow.subtle { opacity: 0.12; }
    #actionRow.subtle:hover { opacity: 1; }
    #actionRow.hidden { display: none; }
    .actPrimary { background: #fafafa; color: #000; border-radius: 999px; padding: 11px 18px; font-weight: 800; font-size: 13px; box-shadow: 0 8px 28px rgba(0,0,0,0.65); }
    .actGreen { background: #3ecf8e; color: #000; border-radius: 999px; padding: 11px 18px; font-weight: 800; font-size: 13px; box-shadow: 0 8px 28px rgba(0,0,0,0.65); }
    .actGhost { background: #141414; color: #fafafa; border: 1px solid rgba(255,255,255,0.16); border-radius: 999px; padding: 11px 16px; font-weight: 700; font-size: 13px; box-shadow: 0 8px 28px rgba(0,0,0,0.65); }
  </style>
</head>
<body>
  <div id="wrap" ondblclick="toggleFS()">
    <img id="feed" alt="Slengine Live Stream" />
    <div id="wait">
      <div class="badge">SLENGINE · LIVE RELAY</div>
      <div class="title">Warte auf Handy-Bildschirmübertragung …</div>
      <div class="sub">Tippe in Slengine auf deinem Handy auf <b>„Live starten“</b> und wechsle zu Brawl Stars.</div>
      <div class="tip">Keine IP in Chrome sichtbar? Klicke unten auf <b>„App-Fenster ohne Leiste (.bat)“</b> (öffnet ein sauberes Fenster ohne Adressleiste für Discord) oder auf <b>„Vollbild“</b> (F11).</div>
    </div>
  </div>
  <div id="actionRow">
    <button class="actPrimary" onclick="toggleFS()">Vollbild (Adressleiste weg)</button>
    <a class="btn actGreen" href="/Slengine-Live.bat" download="Slengine-Live.bat">App-Fenster ohne Leiste (.bat)</a>
    <a class="btn actGhost" href="/Slengine-Live.html" download="Slengine-Live.html">IP-freier Tab (.html)</a>
  </div>
  <div id="bar">
    <span class="pill" id="fps">WARTET</span>
    <button onclick="toggleFit()" id="fitBtn">Strecken</button>
    <button onclick="openClean()">Popup</button>
    <button onclick="toggleFS()">Vollbild</button>
  </div>
  <script>
    const img = document.getElementById('feed');
    const wait = document.getElementById('wait');
    const fpsEl = document.getElementById('fps');
    const actionRow = document.getElementById('actionRow');
    let attached = false;

    function syncActionRow() {
      if (document.fullscreenElement || window.innerHeight >= screen.height - 20) {
        actionRow.classList.add('hidden');
      } else {
        actionRow.classList.remove('hidden');
      }
    }
    document.addEventListener('fullscreenchange', syncActionRow);
    window.addEventListener('resize', syncActionRow);
    window.addEventListener('keydown', (e) => { if (e.key === 'f' || e.key === 'F') toggleFS(); });
    syncActionRow();

    function toggleFS() {
      if (!document.fullscreenElement) {
        document.documentElement.requestFullscreen?.();
      } else {
        document.exitFullscreen?.();
      }
    }
    function toggleFit() {
      img.classList.toggle('fill');
      document.getElementById('fitBtn').textContent = img.classList.contains('fill') ? 'Original' : 'Strecken';
    }
    function openClean() {
      const origin = window.location.origin;
      const w = window.open('', 'SlengineLive', 'popup=yes,width=1280,height=860,menubar=no,toolbar=no,location=no,status=no');
      if (!w) {
        window.open('/obs', 'SlengineLive', 'popup=yes,width=1280,height=860');
        return;
      }
      w.document.open();
      w.document.write(
        '<!doctype html><html><head><meta charset="utf-8"><title>Slengine Live</title>' +
        '<style>html,body{margin:0;width:100%;height:100%;background:#000;overflow:hidden}img{width:100vw;height:100vh;object-fit:contain;display:block}</style>' +
        '</head><body><img id="f" src="' + origin + '/stream?t=' + Date.now() + '"/>' +
        '<script>const f=document.getElementById("f");f.onerror=()=>setTimeout(()=>{f.src="' + origin + '/stream?t="+Date.now()},800);<\/script></body></html>'
      );
      w.document.close();
    }

    img.onload = () => {
      img.classList.add('live');
      wait.classList.add('hidden');
      actionRow.classList.add('subtle');
    };
    img.onerror = () => {
      attached = false;
      img.classList.remove('live');
      wait.classList.remove('hidden');
      actionRow.classList.remove('subtle');
      img.removeAttribute('src');
    };

    async function checkStatus() {
      try {
        const r = await fetch('/status?t=' + Date.now(), { cache: 'no-store' });
        const j = await r.json();
        if (j.live) {
          fpsEl.textContent = 'LIVE · ' + (j.fps || 20) + ' FPS';
          if (!attached) {
            attached = true;
            img.src = '/stream?t=' + Date.now();
          }
        } else {
          fpsEl.textContent = 'WARTET';
          if (attached) {
            attached = false;
            img.classList.remove('live');
            wait.classList.remove('hidden');
            actionRow.classList.remove('subtle');
            img.removeAttribute('src');
          }
        }
      } catch (e) {}
    }
    checkStatus();
    setInterval(checkStatus, 1000);
  </script>
</body>
</html>
"""
}
