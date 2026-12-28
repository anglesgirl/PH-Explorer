## v1.8.12 (fork test) — hembed CDN77 IP-pool counter (how many IPs does mobile actually reach?)
- **New Settings entry “Count hembed IPs”**: enumerates the vdownload.hembed.com CDN77 pool on the device's current network by querying the default custom DoH (Cloudflare Gateway) at least 30 times (A+AAAA for the host and its CNAME target 1497203185.rsc.cdn77.org; answers rotate ~5 IPs with ~15s TTL), merges every distinct IPv4/IPv6 with sighting counts, PTR and /24 (IPv6 /64) labels, then probes each IPv4 once with plain TLS (real SNI, cert_ok checked against hembed.com names) plus a tcp#9 control only when plain TLS connected but failed at the TLS/HTTP layer. 79.127.235.52 (user-confirmed mobile-allowed SGP node) is always added as an extra candidate even when DNS does not return it. IPv6 addresses get a TCP-only check and are counted separately.
- **Counts, split by layer**: the result page and the shareable JSON report total enumerated IPs, IPv4/IPv6 counts, TCP-ok count, TLS+cert reachable count, and full HTTP-ok count (200/206), with per-IP lines (network, PTR, sightings, method, failed stage tcp/tls/http, error, ms, HTTP code). This distinguishes “mobile cannot reach the IP at all” (tcp) from “IP reachable but TLS blocked” (tls) — fragmentation cannot fix the former.
- **Signed query handling**: the optional input accepts the full mp4 URL or ?secure=... and uses it in memory only for the HTTP check (Range bytes=0-1023). It is never committed, never written to the Release notes, and only masked (prefix + length) in results/diagnostics. Left blank, the HTTP status is reference-only and “reachable” (TCP+TLS+cert_ok) is the verdict.
- **Share hembed results**: exports a timestamped JSON (version + carrier in the filename) via the same system share sheet as diagnostics (ACTION_SEND application/json; desktop download fallback). Carrier evidence fields are included unchanged.
- Everything else is unchanged from v1.8.11: custom DoH default, real-SNI fragmentation incl. telecom (.40, tcp#9)-first real browsing, data-subscription carrier detection with 广电 46015 separate, POST /api/net_probe route, share-diagnostics-as-file.

## v1.8.11 (fork test) — telecom real browsing tries .40 + tcp#9 first
- **Real-path tcp#9 on telecom only**: in the v1.8.10 matrix, China Telecom (.40) succeeded 6/82, all on .40 with cert_ok — tcp#9 was the most stable at 3/5, frag#1/#4/#5 1/3 each, plain TLS/frag#0/#2/#3 0/3, frag#6/#7/tcp#8 0/5, .41 zero successes. Real browsing (Shield on) now tries (.40, tcp#9) first when the resolved carrier is telecom, reusing the exact profile-9 TCP-segment send path the probe validated (whole ClientHello record as TCP segments, first segment up to mid-SNI, 300ms gap, real SNI unchanged), then falls back to the existing candidate order, frag rotation and retries unchanged.
- **Other carriers unchanged**: broadcast measured tcp#9 at 0/5, so tcp#9 is NOT put first and NOT added to the rotation for broadcast/mobile/unicom/other/unknown — they keep the exact v1.8.10 behaviour. A saved best_combo (frag#0-5 with >=2 measured successes) still outranks the telecom tcp#9 default.
- **Diagnostics**: each successful real connection records the actual ip + method (profile_used; plain TLS = -1) in real_connect, returned by /api/net_config, /api/diagnostics and included in the shared diagnostics file together with telecom_tcp9_first, so a shared file shows whether tcp#9 carried the load.
- Probe matrix, carrier detection (data subscription, 广电 46015 separate), share-as-file, cert_ok checks, custom DoH default and the POST /api/net_probe route are unchanged from v1.8.10.

## v1.8.10 (fork test) — new probe variants; matrix trimmed to .41/.40 only
- **New probe-only variants**: frag#6/#7 are record splits (same cuts as #0/#5) with 200ms/500ms gaps; tcp#8/#9 send the whole ClientHello record as TCP segments (first segment 1 byte / up to mid-SNI, 200ms/300ms gap, real SNI unchanged). They run 5 rounds when TCP connects, standard methods (frag#0-5 + plain TLS) keep 3 rounds. New variants are probe-only this version and do NOT auto-promote into real browsing.
- **Matrix trimmed per user instruction**: only the two verified IPs 66.254.114.41/.40 are probed now (2 IPs x 7 methods x 3 rounds + 2 IPs x 4 new methods x 5 rounds = 82 attempts max). The v1.8.8 secondary (.42/.39/.46/.47) and timeout-class liveness IPs were fully measured on telecom/broadcast with zero successes, so they are no longer re-measured; historical rows stay in net_probe_stats.jsonl untouched.
- **Paced attempts**: 0.9s pause between consecutive attempts on the same IP so the matrix does not look like a burst scan; matrix budget 150s, button waits 190s. On TCP-refused networks rounds shrink to 1 (22 attempts).
- Carrier detection (data subscription, 广电 46015 separate), manual-override marking, diagnostics evidence fields, share-as-file, cert_ok checks and the custom DoH default are unchanged.

## v1.8.9 (fork test) — fix instant "Not found" on Test direct connection (missing POST route)
- **Root cause**: v1.8.8's frontend switched the probe button to POST /api/net_probe (to carry carrier_info), but server.py only had the GET branch registered; POST requests fell through to the generic 404 handler (`{"error": "Not found"}`), so the button failed instantly with no matrix run. The POST branch is now registered in do_POST next to /api/net_config.
- **Clearer errors**: the probe button now distinguishes endpoint 404 (shows `/api/net_probe · HTTP 404` + version-mismatch hint), server errors (HTTP status + server message) and an all-failed probe (normal staged result). No more bare "Not found".
- Full v1.8.8 probing restored: primary .41/.40 full matrix 42 attempts, secondary .42/.39/.46/.47 reduced matrix 24 attempts, 12 timeout-class IPs one TCP liveness check each (78 total, ~80s budget, button waits 110s). Carrier detection (data subscription, 广电 46015 separate), diagnostics evidence fields, share-as-file and cert_ok checks unchanged.

## v1.8.8 (fork test) — carrier detection follows the data SIM; 广电 separate; extra IPs probed
- **Carrier detection fix**: detection now uses the default DATA subscription's TelephonyManager (networkOperator / MCC+MNC) instead of the plain default TelephonyManager, which on dual-SIM phones follows the default voice slot and mislabelled every network as China Telecom. The SIM operator is still read and shown separately; when network and SIM carriers differ, the data-network carrier wins for statistics and both are shown in the UI and diagnostics.
- **China Broadcasting (广电) is its own label** (`broadcast`), not folded into China Mobile. MCC/MNC mapping (460=China): 电信 46011/46003/46005; 移动 46000/46002/46004/46007/46008/46013 (+46020 铁通 as mobile group); 联通 46001/46006/46009/46010; 广电 46015. Unknown PLMNs fall back to `other` with the raw MCC/MNC preserved. Manual selection still overrides auto-detection and is marked as manual in the UI.
- **Diagnostics evidence**: the shared/copied diagnostics and each matrix record now include sim_operator_name, network_operator_name, network_operator (MCC/MNC), sim_operator, data_subscription_id, manual label, detected carrier and final carrier. Existing net_probe_stats.jsonl rows are NOT rewritten; old rows simply lack the new fields and stay auditable as-is.
- **Extra IPs probed** (same run): primary .41/.40 keep the full matrix (7 methods x 3 rounds). Secondary .42/.39/.46/.47 get a reduced matrix (frag#0, frag#3, plain TLS x 2 rounds). Timeout-class IPs (.35-.38, .43-.45, .48-.50, 115.40/.41) get one quick TCP liveness check each. Per attempt the peer certificate is checked against pornhub.com: cert_ok/http_status are recorded and a cert mismatch is never counted as success. Matrix budget widened to ~80s (button waits 110s).
- All v1.8.6/v1.8.7 behaviour retained (per-carrier stats, share-as-file, prefer proven combo for primary IPs only).

## v1.8.7 (fork test) — share diagnostics as a file; matrix always probes both verified IPs
- **Share diagnostics file**: Settings → Diagnostics now has a "Share diagnostics file" button next to Copy Debug Info. On Android it writes a timestamped JSON file (version + carrier in the name, e.g. ph-explorer-diagnostics-v1.8.7-telecom-20261228-124100.json) and opens the system share sheet (ACTION_SEND, application/json) so it can be sent directly to Telegram etc. instead of copy-pasting long text. On desktop it downloads the same file. Copy Debug Info is kept as fallback. The file contains the same diagnostics as copy (net_config without secrets, latest probe stages, matrix attempts, per-carrier aggregates, recent records, app version, carrier label) — no keys, cookies or passwords.
- **Matrix IP fix**: the multi-round matrix now always probes both verified IPs (66.254.114.41 and .40) even when that run's DNS only returned one of them. In v1.8.6 a China Telecom run whose custom DoH returned only .40 showed only .40 in the success-rate summary (frag#3 1/3 was the sole success) — that was missing coverage, not a display filter.
- All v1.8.6 behaviour retained: carrier labels, 42-attempt matrix, net_probe_stats.jsonl persistence, prefer-proven-combo browsing.

## v1.8.6 (fork test) — multi-round matrix probe, per-carrier success stats, prefer proven combo
- **Matrix probe**: Test direct connection now also runs 2 candidate IPs (66.254.114.41 / .40) x 7 methods (frag profiles 0-5 + plain-TLS control) x 3 rounds (1 round if TCP never connects), each attempt on a fresh TCP connection with real SNI, recording failed stage (tcp/tls/http), error and ms. Total budget ~55s; the button waits up to 75s.
- **Per-carrier stats**: attempts are persisted to net_probe_stats.jsonl on the device (4000-line cap) tagged by carrier (telecom/mobile/unicom/other/unknown). Android auto-detects the carrier without new permissions; a manual Network selector in Settings overrides it. Aggregates are served by GET /api/net_probe_stats and included in Copy Debug Info.
- **Prefer proven combo**: in real browsing, the most recent successful IP+frag profile for the current carrier (needs >=2 successes) is tried first, reducing first-load failures (e.g. China Telecom). Plain-TLS control and longer-interval profiles 4/5 are probe-only for now.
- New frag profiles 4/5 (longer split intervals) are included in probing to measure whether they help on networks where nothing has worked yet (e.g. China Mobile); no unverified bypass is forced into real browsing.
- Simplified Chinese UI retained; default DoH remains the custom Cloudflare Gateway endpoint.

# PH-Explorer v1.8.5 — 探针 TLS 与真实浏览对齐（四档轮换）+ 简体中文界面
直连修复、中文界面与自定义 DoH 测试版（由社区 fork 维护，基于 v1.8.0 commit 9540330）：
- **探针 TLS 对齐真实路径（v1.8.5）:** 手机实测首页已能加载、但“测试直连”仍报失败——旧探针每 IP 只试 1 个分片档位即判失败，而真实浏览经全局轮换 + 多轮重试最终成功。探针现与真实路径对齐：同候选顺序（DNS 的 .41 在前、回退 .40 在后）、每 IP 依次试全部 4 档分片（每档新 TCP 连接、真实 SNI），任一成功即判 TLS 通过并记录 `working_frag_profile`；全部失败才报 `failed_stage=tls`。
- **回退 IP 与代理实测（v1.8.4）:** 候选列表在 DNS IP 之后加入同等服务回退 `66.254.114.40`（探针与实际浏览一致）；探针尝试最多 4 个候选 IP；直连失败且已填自定义代理时实测代理隧道（`proxy_ok`/`hint`）。保留真实 SNI 分片、自定义 DoH 默认端点与简体中文界面；`1.1.1.1` / `8.8.8.8` 仅作最后兜底。
直连修复、中文界面与自定义 DoH 测试版（由社区 fork 维护，基于 v1.8.0 commit 9540330）：
- **TCP 层拦截定位（v1.8.4）:** 手机实测自定义 DoH 已通、但到 Pornhub IP 的 TCP 连接被快速拒绝（RST）。探针现尝试最多 4 个候选 IP；直连失败且已填自定义代理时，新增 `proxy` 阶段实测代理隧道（结果含 `proxy_ok` / `direct_ok` / `usable` / `hint`），界面直接提示“经代理可用”或“请填自定义代理”。保留真实 SNI 分片、自定义 DoH 默认端点与简体中文界面；`1.1.1.1` / `8.8.8.8` 仅作最后兜底。
- **分段直连探测（v1.8.3）:** “测试直连”强制先走自定义 DoH，分阶段短超时（自定义 DoH / 兜底 DoH / 系统 DNS / TCP / TLS 分片 / HTTP 各自独立计时，总预算 20 秒，前端 25 秒上限），结果返回 `failed_stage`、每阶段耗时/IP/错误类型；“复制调试信息”包含最近一次探针完整结果与网络配置。
- **直连修复（Shield ON 也能打开首页）:** 增强 TLS ClientHello 分片（4 档轮换：1 字节首记录 + SNI 内切分 + 长间隔），多 IP 候选自动回退，分片全失败时回退普通 TLS；安卓全新安装默认开启 Shield；新增设置里的“测试直连”与 `/api/net_probe` 诊断。
- **自定义 DoH（v1.8.2）:** `1.1.1.1` / `8.8.8.8` 在部分手机网络上不可达，已不再作为默认解析路径。默认改用自定义 Cloudflare Gateway DoH 端点 `https://82sew1c85i.cloudflare-gateway.com/dns-query`，支持 dns-json 与 dns-message 两种格式、A/AAAA 解析；设置页新增可编辑的“自定义 DoH 地址”输入框，保存后立即生效并清 DNS 缓存；`1.1.1.1` / `8.8.8.8` / Quad9 仅在自定义端点全部失败时兜底。已有配置会保留原来的开关状态，仅自动补上默认 `doh_url`。
- **简体中文界面:** 系统为中文时自动中文，也可在“探索设置 → 界面语言”手动切换中文/英文（保存在本设备）。覆盖首页、搜索、播放器控件、设置、Shield/网络、下载、Shorties、收藏/历史、媒体库与支持聊天等主要界面；视频标题、演员名、标签等站点内容保持原文。
#### Download Native Android Edition
- Tap **`PH-Explorer-Android.apk`** below on your Android phone or tablet (Android 8.0+) to install or update cleanly in-place!
#### Download Desktop Edition (Windows / macOS / Linux)
- Download **`PH-Explorer-Desktop.zip`** below, extract it, and run `start_server.bat` (Windows) or `./start.sh` (macOS / Linux).
---

#### New Features in v1.8.0
- **Vertical Shorties Theater (Instant Pre-Warmed Playback)**:
  - Browse Pornhub Shorties in a sleek, responsive vertical theater with server-side HLS manifest + first-segment RAM pre-warming for near-instant `<50ms` start times.
  - Includes **Click-to-Switch Quality** on every Shortie (strictly respecting your global Preferred Video Quality by default), tuned **PC mouse-wheel snap scrolling**, keyboard arrow navigation, auto-advance toggle, double-tap Favorites, and 1-click Turbo Download.
- **Built-In Anti-DPI Network Shield + DoH ISP Bypass (`$0` / Zero-VPN)**:
  - New **Shield** toggle in the top-right corner combines encrypted `1.1.1.1` / `8.8.8.8` **DNS-over-HTTPS (DoH)** with pure-stdlib **TLS `ClientHello` SNI record & packet fragmentation** to bypass both ISP DNS poisoning and ISP Deep Packet Inspection (DPI) blocks at **100% full native download speed** without needing a slow VPN.
  - Added optional **Custom HTTP/HTTPS Proxy** configuration in **Settings -> Network** (on both Desktop and Android) for hard country IP geo-blocks.
- **Floating Mini-Player, Up Next Play Queue & Continue Watching Shelf**:
  - **Floating Mini-Player:** Keep your video playing in a compact corner player while browsing feeds, searching, or checking collections.
  - **Up Next Queue:** Queue videos with *Play Next* or *Add to Queue* directly from any card's `⋮` / long-press menu.
  - **Continue Watching Bar:** Instant horizontal resume shelf at the top of Home with live progress bars and fallback poster recovery (freely toggleable in **Explorer Settings**).
- **Crash-Safe Auto-Resuming Turbo Downloader, Speed Cap & Parallel HLS Engine**:
  - Closing or restarting the app mid-download now **automatically detects and restores unfinished downloads** from disk (`unfinished_downloads.json` + `.part` chunks) so progress is never orphaned.
  - Upgraded HLS fallback downloader to an **8-worker parallel segment engine**, added an optional live **Download Bandwidth Speed Cap** (MB/s), and added zero-FFmpeg local MPEG-TS offline playback on Android.
- **Time-Period Search Filters, Editable Sleep Timer & Sleek Minimalist Scrollbars**:
  - Filter global Pornhub searches by **All Time**, **Today**, **This Week**, **This Month**, or **This Year**.
  - Added an editable **Sleep Timer** in Settings (off by default, custom minute input) that gently pauses playback when time expires.
  - Redesigned scrollbars across the entire app into a sleek, ultra-clean dark pill and retired legacy PH-Classic clutter for a unified neutral charcoal aesthetic.

#### Bug Fixes & Stability Hardening (50+ Fixes Across `SEC1`–`SEC5`)
- **Fixed Android `HTTP 474` / `403` CDN Download Errors with DoH Enabled:** Added smart `*.phncdn.com` carrier Geo-DNS fallback, watch-session cookie/Referer binding, mid-download expired-token URL auto-healing, and automatic MP4-to-HLS download fallback.
- **Fixed Tab-Switch False "Connection Cut Off" Banner:** Switching away from Home and returning no longer aborts or misreports background SWR refreshes as connection failures.
- **Fixed Exact-Word, Hyphen & Underscore Search / MDM Matching Bugs:** Searching exact words like `"freeze"` or matching filenames containing `-` and `_` in Library Manager (MDM) now normalizes punctuation and performs smart prefix/HTML fallback so valid matches are never missed.
- **Fixed `#*T0*#` Comment Timestamps & `2`-Reply Truncation:** Pornhub's `#*T0*#` / `#*T1*#` timestamp tokens now render cleanly as clickable `0:00` seek links, and comment threads with more than 2 replies now include a working **Load more replies** expander.
- **Eliminated Slow-Connection Request Storms:** Deduplicated in-flight `/api/hd_thumbs` batches, capped background prefetch retries, surfaced real Shorties timeout diagnostics, and hardened Chaquopy Android RAM cache limits.
