# Fight Night Round 4: WebView launcher v1 (made by Shadow Xavier)

Files: index.html, images/wide.jpg, images/crew.jpg → app/src/main/assets/launcher/
Load file:///android_asset/launcher/index.html. Package: com.fightnight4.volvisionmods

## Screen size (no cropping)
Design 1088x540 (2:1). It scales itself to fit and never crops.
- WebView match_parent, no padding
- setUseWideViewPort(false), setLoadWithOverviewMode(false), setTextZoom(100), no zoom, NO setInitialScale()
- Immersive full-screen before loading, cutout SHORT_EDGES, no inset padding (Android 15)
- configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden"; call refit() after hiding bars or rotating

## WebView
javaScriptEnabled, domStorageEnabled, allowFileAccess, mediaPlaybackRequiresUserGesture=false, hardware accelerated, black bg.
addJavascriptInterface(bridge,"Android"). All methods are @JavascriptInterface with String args. Getters return JSON strings (null = page uses safe defaults).

## The 14 v1 features and their bridge calls
1. PICK THE GAME
   - pickIso(): SAF ACTION_OPEN_DOCUMENT for an .iso
   - pickFolder(): ACTION_OPEN_DOCUMENT_TREE for an extracted game folder
   - autoDetect(): search Download, Documents, the internal storage root and SD card for an .iso or game folder; call onScanProgress(0-100)
   - Take persistable URI permission, save the choice, then call onGameStatus('{"chosen":true,"type":"iso|folder","name":"Fight Night Round 4","path":"..."}')
   - getGameInfo(): same JSON, used at start
2. PLAY: launchGame(mode). mode = "continue" if a save exists, else "new". Apply all settings and the layout, then start the game. When the game closes, call onGameExit().
3. SETUP CHECKLIST: getSetupStatus() returns {"game":bool,"code":bool,"graphics":bool,"codeInfo":"...","gfxInfo":"..."}
   - game = a valid ISO or folder is chosen
   - code = the game files match the version this port was built for (hash or title check) AND the game code is prepared or extracted. prepareCode() does that work, sends onScanProgress, then calls onSetupStatus(json)
   - graphics = a Vulkan device exists with the needed version and the selected driver loads; otherwise set gfxInfo to the reason
   - PLAY is blocked until all three are true, and the page sends the user to the right screen
4. RENDER SCALE: setSetting("scale","0.25"…"1.5", step 0.05)
5. FPS METER: setSetting("fpsMeter","true|false"): show an FPS counter in game
6. PRESET: setSetting("preset","fast|balanced|custom"). fast = 0.5 scale, balanced = 0.75. Moving the slider sets custom.
7. TOUCH CONTROLS: setSetting("tsize","50-150") (percent) and setSetting("topacity","10-100") (percent)
8. LOGS: getLogs() returns text, copyText(text), shareLogs() (share the log file with a FileProvider)
9. SAVE DATA: exportSave() saves a .zip to Downloads or via SAF CreateDocument; importSave() picks a .zip and replaces the saves. Then call onSaveStatus("export|import",true/false). getSaveInfo() returns {"hasSave":bool,"slot":"...","ago":"2h ago","progress":58,"respect":"4/5"} (progress and respect optional).
10. CLEAR SHADER CACHE: clearShaderCache() deletes the pipeline and shader cache folder
11. GPU INFO: getGpuInfo() returns {"gpu":"Adreno 740","vendor":"Qualcomm","vulkan":"1.3.x","driver":"...","ram":"8 GB","cpu":"8 cores","android":"14","device":"Poco F5"}
12. TURNIP DRIVER: getDrivers() returns [{"id":"system","name":"System driver","info":"Built-in"},…]; installDriver() picks a .zip, extracts it to the drivers folder, then calls onDrivers(json); deleteDriver(id); setSetting("driver",id) loads it at launch (adrenotools or your loader)
13. CONTROL EDITOR (built into the HTML): setLayout(json) is called on save. getLayout() returns the saved layout. The JSON is an array of {"id":"LS|RS|DPAD|A|B|X|Y|LB|LT|RB|RT|BACK|START","x":0-1,"y":0-1,"w":px,"h":px,"shape":"..."}. x and y are the CENTER as a fraction of the screen; w and h are at 1088x540 design size × tsize%. The in-game touch overlay must read this.
14. LANGUAGE, VOLUME, ABOUT: setSetting("lang","English|Français|Deutsch|Español|Italiano"), setSetting("volume","0-100"), getVersion(), openUrl(url), checkUpdate()

Other calls: getDeviceInfo() returns {"temp":41,"battery":82,"pad":true}, getNews() returns ["+ …"], quit(); openSection(id) and onLauncherReady() are optional.

## Java → JS (webView.post + evaluateJavascript, quote strings with JSONObject.quote)
onGameStatus(json) · onSetupStatus(json) · onScanProgress(n) · onSaveStatus(what,ok) · onDrivers(json) · onLogs(text) · onGameExit() · onBack() · refit()

## Input
onBackPressed → onBack(). Gamepad keys: D-pad → Arrow keys, A → Enter, B → Escape, Y → "y", X → "x".
In the control editor: X/Y pick a button, D-pad moves it, A or B saves.

---
## Extra in the Fight Night launcher (Cover Flow design)
- Same bridge as Saints Row (`window.Android`, String args). New optional calls:
  - `getFeatures()` -> JSON `{"hide":["cheats"]}`. Cards listed in `hide` are not shown. Use it to hide cheats until the game side supports them.
  - `clearLogs()`, `getLogs()` -> String, `openSection(id)` (id = game, play, gfx, gpu, cheats, saves, ctl, set, logs, about, editor), `onLauncherReady()`, `getDeviceInfo()` -> `{battery,temp,pad}`.
- New settings sent with `setSetting(key,value)`: `vibration`, `keepAwake`, `autoBackup`, and cheat toggles `cStamina`, `cGloves`, `cHeal`, `cCuts`, `cSlow`, `cPower` (true/false). Read them in the game side and apply.
- Same screen rules: stage is 1088x540, scaled to fit with letterbox, never cropped. Keep the WebView settings from the Saints Row README.
- Package name: com.fightnight4.volvisionmods
- Images are in `images/` (keep this folder next to index.html in assets).

---
## UPDATE v3 — Fly Card home + real settings

Home screen: 7 cards (PLAY, FILES, GRAPHICS, AUDIO, CONTROLS, GPU DRIVER, EXTRAS). Look: Fly Card only (cards fly up-left). Pictures: images/p1..p10.jpg.

New `setSetting(key,value)` keys (all values arrive as strings):
- fps 20|30|60 (default 30) — frame rate limit
- res "640x360"|"960x540"|"1280x720"|"1600x900"|"1920x1080" (default 1280x720)
- upscale off|fsr-soft|fsr-sharp (default fsr-sharp)
- queue 1|2|3 (default 3) — frames queued for the GPU
- texRead off|careful|always (default careful)
- turnip auto|on|off (default auto; only matters for a Mesa Turnip driver)
- fpsMeter true|false, perfHints true|false (default true)
- audioOut aaudio|opensl (default aaudio), audioBuf 21|32|43|64|86 ms (default 43)
- touch always|auto|off (default always), vibration true|false (default true)
- recordAudio off|30|60 (writes audio_dump.wav in the game folder)
- profiler true|false (writes profiler.log)
- driver (id from getDrivers), plus the older keys (volume, tsize, topacity, keepAwake, autoBackup, lang, cheats cStamina…cPower, preset)

New bridge call: `Android.openRemap()` — open the "Remap buttons" screen (the launcher shows a toast if it is missing).
Other calls are unchanged (pickIso, pickFolder, autoDetect, prepareCode, installDriver, copyLogs, shareLogs, clearLogs, exportSave, importSave, openSite, checkUpdate, getLogs, getFeatures, openSection, onLauncherReady).
No "this app" text anywhere. Package name for this game: com.fightnight4.volvisionmods. Credit: MADE BY SHADOW XAVIER.
