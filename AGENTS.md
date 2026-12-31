# CheckMate reverse engineering workspace

DEX files of `com.splendapps.checkmate` (CheckMate chess app) plus two
deliverables:

1. `dex patch` — smali patch that adds a per-move "FEN" button (merged in PR #1).
2. `xposed/` — Xposed/LSPosed module `dev.kagonn.copyfen` (no APK re-signing of
   the game required). Current features: per-move Copy FEN chip, Stockfish 15.1
   best-move arrow on the board, settings dialog.

## App internals (verified against classes*.dex)

- Board view: `com.splendapps.checkmate.widget.chessboard.ChessBoardView`
  (extends `GridLayout`, not obfuscated).
  - Cells are laid out row-major from the top: `o[i]` sits at row `i/8`,
    column `i%8` (`c(View,int)` uses `GridLayout.spec`).
  - The board view numbers squares with **a8 = 0 … h1 = 63**, i.e.
    `L = (8 - rank) * 8 + file`. This is NOT the usual a1 = 0 convention:
    `setFen` parses with `(q-1-row)*p + file` and `H()` maps a logical square
    to the displayed one as `getFlip() ? 63 - L : L`. `getFlip()` is true when
    the board is rotated (Black at the bottom). Using a1 = 0 here draws the
    arrow 180° off (a White move ends up on Black's squares).
  - `o:[Lue3;` holds 64 square cells; `ue3.c` is the `g90` square view
    (exists for every square, also empty ones).
  - `o(Canvas, g90 from, g90 to, int color, float strokeFrac, float headFrac)`
    draws an arrow between two square views. The app uses (0.10, 0.35) for
    lesson arrows and (0.05, 0.22) for thinner arrows.
  - `setLessonArrows(List<m90>)` stores arrows drawn in `dispatchDraw`;
    `m90(ky3 from, ky3 to, int color)`.
  - `dispatchDraw(Canvas)` is public final — hook it to draw on top of the board.
- FEN of the current position: `activity.o0()` (returns `t00`) then
  `t00.h()` — full 6-field FEN.
- Engine settings: depth (0 = use `go movetime`, >0 = `go depth`), threads and
  hash. A running search is aborted by position key when the board changes, and
  the settings dialog reports the depth the engine actually reached.
- GameOnlineActivity.onStop marks the game invisible (R0().f(false)), removes the
  clock runnables (I0, z0) and unregisters the network callback, so the match
  stops when the app is backgrounded. Replacing the onStop body freezes the app
  on return, so the module only restores the visibility flag: R0() is hooked to
  keep the game state and onStop sets u12.f(true) again.
- The icon follows every resumed activity (Activity.onResume hook), so it is
  present on screens without a board such as matchmaking and the continue panel;
  it is skipped inside its own settings dialog.
- `t00.v()` returns 1 when White is mated? No: 1 = White wins, -1 = Black wins
  (r() is white to move), 99 = draw. The user colour comes from `board.h`
  (user type) compared with the static a/b fields.
- The diagnostics show the last result (Menang/Kalah/Seri from the state, or the
  wording of the result panel) and the final FEN, so an early restart can be
  checked against the position.
- Move sounds come from `q81` (SoundPool) through `uw.x0(p81)`; nothing checks
  the foreground there, so they keep playing in the background while the process
  lives. The optional "Bunyikan langkah saat di latar belakang" setting makes the
  module call `uw.x0(p81.d)` itself when a position changes in the background.
- The score line comes from the UCI `info ... score cp|mate` of the running
  search, flipped to White's point of view: +1.03, -0.30, M5, -M3. The value is
  drawn bold and green when White leads, red when Black leads (Settings uses a
  SpannableStringBuilder over the diagnostics text).
- System-wide icon: the module APK ships `Launcher` (launcher entry that asks for
  "draw over other apps" and starts/stops the icon) and `OverlayService`
  (foreground service with a draggable TYPE_APPLICATION_OVERLAY icon). Tapping it
  broadcasts `dev.kagonn.copyfen.SHOW_SETTINGS` to the host and brings the app to
  the front; the module registers that receiver on the first resume and calls
  `Settings.showDialog`, or defers it until the next resume.
- `Settings.showDialog` is guarded by a `dialogOpen` flag: repeated taps on the
  floating icon used to stack one dialog per tap. The overlay icon also ignores
  taps within 700 ms.
- The gear opens `OverlayPanel`, the single control surface, drawn above every app
  with four tabs: Status (score, best move, side, result, FEN with Salin FEN),
  Auto (six toggles, two steppers), Engine (depth, threads, hash, think time) and
  Log (150 lines, Salin log, Bersihkan). Settings are edited here, not in the app.
- Opponent type comes from the app, not from guessing: `Player.isBot()` is
  `id.isEmpty()`, and `GameOnlineActivity` itself calls it before offering a
  profile link, so online games can pair a bot too. Players live in `u12` (`o`,
  `p`) for online and `yy1` (`f`, `g`) for the guest fragment; both are captured
  by constructor hooks because the big activity classes cannot be reflected on.
  Our own account id comes from `FirebaseAuth` so the other one is the opponent.
  Computer and guest screens are recognised from `lastActivity`.
- Force close lives in the Sistem tab. The panel cannot kill the host itself: a
  different uid forbids it, so it broadcasts `kill_host` and `SettingsBridge` ends
  the host pid after 250 ms, once the broadcast is delivered. `killBackgroundProcesses`
  is only the fallback for a host that stopped answering, and it reaches a
  backgrounded app only. Killing the module app removes the gear and the panel; the
  hooks injected into CheckMate keep running until CheckMate restarts.
- The panel never owns state. It broadcasts `dev.kagonn.copyfen.CMD` with
  `key` plus either `toggle` or `step`, and `SettingsBridge` applies it through
  `Settings.setToggle`/`stepNumber` (both reject keys outside a whitelist) and
  answers `dev.kagonn.copyfen.STATE`. The 500 ms poll sends the plain command, the
  log is only shipped when `want_log` is set, so the frequent poll stays small.
  State extras use the prefs key names verbatim, which keeps one vocabulary on
  both sides.
- The settings dialog refreshes its diagnostics and the Stockfish status every
  500 ms while it is open, so FEN, arrow, engine state, last action and the
  heartbeat counter are live.
- There is exactly one icon: the gear drawn by `OverlayService`. Nothing is added
  to the app's own windows any more; `ensureOverlay` only removes leftovers. The
  in-app sliders icon caused every duplicate, missing and unclickable report, so
  the attach code, its touch handler and `liftIcons` are gone. Long pressing the
  FEN chip still opens `Settings.showDialog` as a second way in.
- Reflecting on the big activity classes (GameOnlineActivity and friends) throws
  NoClassDefFoundError: resolving every declared member fails there. Never call
  methods on those activities; read state through the `pz1` controller, which is
  captured by hooking all `pz1` constructors, then `pz1.d.j` for the engine.
- The puzzle solution is read from `PuzzlesActivity.e0` (LiveData) ->
  `w12.m.b[w12.l]` (UCI) and played with the normal auto-play path instead of
  calling `I0()`/`P0()`.
- The app sometimes skips the "Pilih Mode Permainan" sheet and starts at once,
  sometimes shows it; the continue watchdog covers both and clicks the label or
  its nearest clickable ancestor.
- Restart falls back to pressing the app's own "Permainan Baru" / "Main Ulang"
  button when `u()` cannot be called, then a watchdog presses "Lanjutkan" /
  "Teruskan" / "Continue" for up to 12 s because the app asks to continue after
  a restart. The watchdog runs for 30 s, clicks at most once per 0.8 s and stops
  as soon as a different game activity draws a board, because the click budget
  used to run out while the mode sheet was still animating.
- A 500 ms handler heartbeat (started when a game board appears) refreshes the
  settings, polls the FEN and runs the auto features, so nothing depends on the
  board being redrawn. PuzzlesActivity has no `o0()`, so the FEN falls back to
  the `pz1` controller field of the activity.
- Auto new game also hooks the app's own game-over callback, `kz1.x(lz1)`,
  implemented by the merged classes `e52`, `fm1`, `li0`, `qf4` and `yn`; the
  activity is either `thisObject` or a field of it. The engine poll
  (`t00.v()`) stays as a fallback and degrades to the legal-move counter `c`.
- Auto new game: `t00.v()` returns -1/1 (mate) or 99 (draw), 0 while playing.
  On a finished game the module waits `new_game_delay_ms` and calls the
  activity's `u()`, which restarts with the current mode (computer, guest and
  online activities all have it).
- Auto puzzle: `PuzzlesActivity.I0()` returns the next solution move and
  `P0(move)` plays it through the app's own path, so the module just repeats
  that on every new puzzle position (retries while the solution list is empty).
- Auto play: the "AUTO" chip in each move row (or the settings checkbox) applies
  the engine move through the board's own listener, `ChessBoardView.j` (`Lh90`)
  method `f(ky3, ky3)`. That listener runs the app pipeline (`pz1.v`, animation,
  history, computer reply), so no move encoding is duplicated. It only fires on
  the player's turn: board field `h` (`gk5`, `a` = White, `b` = Black) against
  `getWhiteTurn()`.
- Move list adapter: `o02.e(Lo94; I)V`; holder field `u` -> binding `n` is the
  row `LinearLayout`; `o02.c(I)I` is the view type (0 = move row).
- FEN history for a move row: `pz1.j` (ArrayList) + `pz1.j(I)String`;
  position index comes from `o02.b(I)J` / `q02.b`.
- Activity hierarchy: `vw extends uw`; `uw` holds the board (`R`) and `o0()`.
  `GameComputerActivity`, `GameGuestActivity`, `GameOnlineActivity`,
  `GameAnalysisActivity`, `MainActivity`, `PuzzlesActivity`,
  `TutorialActivity` all extend `vw`.
  Only the three game activities get the best-move arrow: analysis/tutorial
  set their own lesson arrows and puzzles would be spoiled.

## Building the module

`xposed/build.sh` (no Gradle): `javac` + D8 (with `xposed/stubs` only on the
classpath) + `aapt`/`aapt add` + `zipalign` + `apksigner` (v1+v2). Native
engine binaries live in `xposed/jniLibs/<abi>/libstockfish.so` and are added
to the APK as `lib/<abi>/libstockfish.so`.

At runtime the module execs the binary from the module package's
`ApplicationInfo.nativeLibraryDir` (extracted by the installer because
`android:extractNativeLibs="true"`), with a fallback that extracts
`lib/<abi>/libstockfish.so` from the module APK into the host app's code cache.

The bundled engine is Stockfish 15.1, but the loader intentionally keeps the
stable UCI filename `libstockfish.so`. To replace it manually with any
Stockfish-compatible UCI engine in MT Manager, replace the matching ABI file
under `lib/arm64-v8a/`, preserving the filename and
executable ELF format, then sign and reinstall the APK. No Java code change is
needed; the module discovers the replacement from its native library directory.

## Building Stockfish 15.1 for Android

Source: `official-stockfish/Stockfish` tag `sf_15.1` (no arm64 target; use
`ARCH=general-64`). Toolchain: NDK r25c. Required tweaks:

- `EXTRACXXFLAGS="-fno-emulated-tls"`, `EXTRALDFLAGS="-static -fno-emulated-tls"`.
  Emulated TLS leaves `PT_TLS` alignment at 8 and Bionic aborts the static
  binary ("executable's TLS segment is underaligned").
- Disable `-flto` (it drops the TLS padding symbol again).
- Add `tls_align.cpp`: `__thread char sf_tls_pad[64] __attribute__((aligned(64), used));`
  to force `PT_TLS` alignment to 64, and add `tls_align.o` to `OBJS`.
- Build arm64: `ARCH=general-64 COMP=clang OS=Android COMPCXX=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android21-clang++`
- Strip with `llvm-strip --strip-all` (1.5 MB).

Verify the result on x86 with `qemu-aarch64-static`:
`(printf 'position startpos moves e2e4\ngo depth 8\n'; sleep 15; printf 'quit\n') | qemu-aarch64-static libstockfish.so`
must print a sensible `bestmove` (send `quit` only after the search finishes).

## Download links

`github.com/.../raw/main/...` goes through a CDN and can serve the previous APK for a
few minutes after a push, which once produced a 32-bit build from a link that pointed
at the 64-bit one. Quote the version, the byte size and the SHA-256 with every link,
and prefer a commit-pinned URL (`raw/<commit>/...`) when it matters.

## Hard rule: 64-bit only

Never ship or build `armeabi-v7a`. The APK carries `lib/arm64-v8a/libstockfish.so`
only; `build.sh` copies that one ABI and `StockfishEngine.extractFromApk` skips every
other ABI. Do not add the 32-bit binary back.

## Environment notes

The sandbox is reset between sessions (this includes `/opt/android-build-tools`):
`sudo apt-get install -y openjdk-21-jdk-headless android-sdk android-sdk-build-tools`
then reinstall `openjdk-21-jdk-headless`,
`android-sdk`, `android-sdk-build-tools`, `qemu-user-static`, `binutils`,
`file` and `pip install androguard` before building.
