# agent 1.7.7

1. Added warm-start Actions (`launch_warm`) for delayed first Activities and foreground returns that create an Activity. Returning to an existing Activity retains hot-start tracking. Restored automatic cold-start tracking on Android 5–9 and improved foreground/background classification before the first draw.
2. Launch Actions, RUM state and automatic LongTask and watchdog ANR filters use the current process lifecycle. Background-origin stalls are filtered. Manual Actions and implicit-state Errors use the state at the time of the call. Explicit Error states are preserved. Crash and ANR reporting now uses occurrence-time evidence where available.
3. Completed event-level RUM `custom_keys` across native, WebView and cache recovery paths. Conflicting concurrent global-context updates preserve previously accepted fields.
4. Fixed Activity resume and upload scheduling delays during network requests and retries. Restricted the internal SQLite provider to SDK operations and bound parameters for queue updates and cleanup.
5. Fixed lifecycle callback cleanup and foreground tracking after SDK shutdown and reinstall. Reduced background checks and watchdog wakeups, and closed file handles and process streams used for CPU, memory and process-start sampling.
6. Default SDK debug logs now use `cacheDir/ft_sdk/logs/`. With Native 1.1.5, reusable crash-report reserves use the cache directory. Existing reports remain available for recovery across upgrades and rollbacks.

---
# agent 1.7.7-beta03

1. Manual `addAction` records the foreground/background state at the time of the call, including when a duration is supplied.
2. Manual `addError(log, message, errorType)` records the current process state at the time of the call. Overloads with an explicit `AppState` use the supplied value.

---
# agent 1.7.7-beta02

1. On Android 8.0 and later, CPU usage sampling now closes the output stream from `top` after each sample, including when reading fails.
2. `DeviceUtils.getStartTime()` now closes the process stat file after each read, including when parsing fails.

---
# agent 1.7.7-beta01

1. Launch Actions, RUM foreground/background state and automatic LongTask and watchdog ANR filters now use the current process's lifecycle. A visible Activity in another process no longer keeps this process in the foreground. Removed the cross-process visibility broadcast and its manifest permission.
2. Shutting down the SDK while an Activity is in the foreground now detaches Fragment and Window tracking callbacks. Reinstalling on the same Activity restores its foreground state and reattaches enabled tracking callbacks without duplicating Fragment Views or key-event handler calls.
3. `appendGlobalContext(HashMap)` and `appendRUMGlobalContext(HashMap)` now skip the entire batch when copying the input detects a concurrent modification. The SDK and Session Replay retain previously accepted fields. Successful calls write back only values changed by `DataModifier`.
4. Restricted the internal SQLite provider to SDK database operations and bound parameters for RUM updates and cache cleanup. Direct calls to the private provider with custom SQL are rejected.
5. CPU and memory sampling now close their proc files after each read, including when a legacy Android CPU sample can open only the first of its two files.
6. Default SDK debug logs and their rotations now use `cacheDir/ft_sdk/logs/`. Existing logs and explicitly configured output paths remain available at their original locations.
7. With a compatible Native library, reusable crash-report reserves use `cacheDir/ftCrashDmp/`. New and previously generated reports share the original durable directory for reporting across upgrades and rollbacks.
8. Pending warm starts expire after 60 seconds. Returning to an existing Activity after an interrupted warm start now preserves hot-start detection.
9. The SDK checks process visibility less frequently while waiting for the first Activity and limits repeated checks after an Activity has been observed.
10. The ANR watchdog avoids unnecessary wakeups during normal main-thread probes. Native crash recovery preserves recorded foreground state when logcat contains similar text.

---
# agent 1.7.7-alpha02
1. Added `launch_warm` and `ActionSourceType.LAUNCH_WARM`. First Activities arriving more than 10 seconds after the captured process origin are measured from their creation boundary to the first draw as warm starts. After the initial draw, background returns that create an Activity also report warm starts, including when all previous Activities were destroyed; foreground navigation and configuration recreation do not create launch Actions. Existing-Activity returns retain `launch_hot` and its 10-second background threshold and Started-to-post-Resume timing. API 21–28 warm starts use the Created callback as an approximate origin. Warm Actions use the ApplicationLaunch context and omit cold-start phase fields and `app_launch_type`. Completed launches retain their measured duration, including observed background intervals in cold starts. Pending initial launches retain delayed RUM reporting; warm first-draw listeners are cancelled on pause, destruction and SDK shutdown.

---
# agent 1.7.7-alpha01
1. Restore automatic cold-start Actions on Android 5–9 (API 21–28), current Activity tracking, lifecycle cleanup, and foreground-return remote configuration refresh without requiring a Plugin upgrade. Legacy hot-start timing approximates the interval from the Started callback to main-loop completion after Resume; API 29+ retains its existing timing. API 21–23 cold starts use the earliest Application hook as an approximate origin and omit pre-Application timing. Unavailable Activity creation boundaries do not produce automatic View loading_time or cold-start Application/first-frame breakdowns. Repeated Application hooks register lifecycle callbacks once. Configuration recreation no longer marks a pending foreground cold start as background.
2. Fixed automatically captured Crash/ANR Error state: Java crashes retain the state captured before stack/logcat collection; watchdog ANRs use the time and state captured when the unacknowledged main-thread probe was posted, as an approximation of the blocking onset; recovered Native dumps decode native state names and foreground flags (ambiguous startup flags from API 28 and below remain unknown); Native dump ANRs and ApplicationExitInfo historical ANRs report unknown occurrence state because their collection/exit state cannot establish the blocking onset. Delayed Error writes and historical Native recovery no longer overwrite the current lifecycle state; historical recovery leaves current-process crash-free counters intact.
3. Filter automatic Looper LongTasks and watchdog ANRs that begin in the background, even if the app returns to foreground before detection completes. An active manual View does not bypass the background-onset ANR filter. Retain existing completion-time filters: LongTasks require foreground completion; watchdog ANRs are also dropped when currently background without an active page View. Native/historical ANRs with unknown onset and manual reporting retain their existing paths. Watchdog detection waits for main-thread recovery and resumes after each candidate, avoiding duplicate reports for one continuous block and allowing later foreground ANRs after a filtered background candidate.

4. Complete RUM `custom_keys` per event from SDK/RUM global context, event properties, user extensions and accepted Crash/ANR provider fields. Merge Browser WebView lists with native user fields, deduplicate names and exclude SDK protocol fields and forged lists while preserving existing values, types and final modifier behavior. View/Action source metadata survives SQLite/file cache recovery without a schema change; older cached events keep their existing data without inferred property sources. Concurrent modification during custom-key snapshot collection or property copying degrades to best-effort data without retrying or propagating that exception to the caller.

5. Fixed missing `foreground_and_background` classification while a foreground-origin cold start is waiting for its first draw: track Activity identities independently of the general lifecycle count, observe hidden UI when Stop is delayed or absent, and recheck sibling-process visibility after the local Activity stops. Created-only routers require background process evidence, while visible paused Activities and configuration recreation retain foreground classification. The startup result freezes at the first draw; the shared visibility monitor continues updating RUM history afterward. Background-origin starts retain `background`.

6. Fixed normal launcher starts being classified as `background` when the first Activity arrives after the Application completion callback. Absence of an Activity in that callback no longer determines launch origin; a background process snapshot before the first Activity is required. Continue observing initially foreground-priority background components until their process state changes or an Activity arrives.

7. Fixed Activity resume and upload scheduling being blocked by ongoing network requests or retry backoff: isolate the scheduling lock from the upload monitor while preserving first-upload delay selection, manual immediate uploads and duplicate-trigger coalescing.

8. Centralized lifecycle visibility transitions for cold-start classification, RUM state history and existing foreground checks. Added package-scoped, signature-permission-protected notifications between running SDK processes, with system-state fallback for unavailable peer observations. This notification path does not start other processes; it is not a complete cross-process historical synchronization protocol. Activity pause alone remains insufficient to mark background.
9. Added frozen interval state to Action events without a database schema change. Errors retain only `error_situation` for application state; network Errors use the original request completion point rather than delayed processing state; Resource state is frozen with its network interval. Incomplete history returns `unknown` unless both foreground and background are proven, including intervals that begin before the earliest retained state. Existing `app_launch_type` and `error_situation` meanings are preserved. SDK shutdown releases the new receiver and pending lifecycle checks.

---
# agent 1.7.6
1. Added percentage sampling APIs for RUM Sessions, Logs, Traces, error Sessions and Replay, with matching remote configuration keys. Fractional percentages and explicit zero are supported; new settings take precedence over deprecated 0–1 APIs, and remote configuration retains priority. Native RUM sampling metadata now reports effective rates as 0–100 percentages, including after remote updates. Pair with `ft-session-replay >= 0.1.9` for the new Replay configuration APIs.
2. Added opt-in Visitor ID through `FTVisitorIdConfig`, `FTRUMConfig.setVisitorIdConfig(...)`, `FTSdk.resetVisitorId()` and `FTVisitorIdInterceptor.install(...)`. Supports process-scoped persistence, a default 24-hour TTL, URL matching, intake exclusions, redirect protection and request-level RUM correlation for OkHttp. Added synchronous `FTWebViewJavascriptBridge.getVisitorid()` so Browser RUM 3.3.16 full/slim bundles can reuse the native ID after host validation; disabled native Visitor ID preserves Browser fallback behavior.
3. Added opt-in HTTP/HTTPS URLConnection Resource collection through `FTRUMConfig.setEnableHttpURLConnectionResource(true)`, with automatic wrapping through `ft-plugin >= 1.3.9`. Supports observed body bytes, total duration, network errors and automatic Trace propagation/RUM correlation. Preserves platform redirects, connection reuse, proxy/authentication handling and cancellation. URLConnection Visitor ID header injection is not supported; unobservable network phases and request/response bodies are not collected.
4. Added native View `network_settled_time` and `interaction_to_next_view_time` (INV), in nanoseconds. Default rules track initial Resources starting within 100 ms of View start and the preceding View's last accepted click within 3 seconds, using exclusive upper boundaries. OkHttp requests capture their owning View/Session at dispatch; response-body completion contributes to network settled time. Added `setInitialResourceIdentifier(...)`, `setLastInteractionIdentifier(...)`, `FTTimeBasedInitialResourceIdentifier` and `FTTimeBasedInteractionIdentifier` for custom timing rules. Metrics persist without a database schema change.
5. Added interval-based `app_state` to View, Resource and LongTask events, and `session_start_reason` to native RUM events, retaining the owning Session metadata for delayed completion and historical ANR recovery. Existing cached records without Session reason metadata report `unknown`.
6. Added `startView(viewName, property, ViewTrackingType)`, `stopView(viewId, property)` and `onCreateView(viewName, loadTime, loadStartTime)` for framework integrations and explicit load origins. Automatic Views and their active Actions close at the same boundary, and delayed stops from replaced View owners are ignored. Manual and legacy View APIs retain caller-controlled lifecycles.
7. Added generic external Session Replay integration APIs for framework/engine recorders, dynamic native recorder ownership and budgeted WebP image encoding through `SessionReplayManager.saveExternalImageResourceV2(...)`. Requires `ft-session-replay >= 0.1.9`; Flutter-specific APIs remain available as deprecated compatibility aliases.
8. Added initialization-only `FTRUMConfig.setEnableHeatMap(boolean)`, disabled by default. Existing Heatmap integrations must explicitly enable it. Disabled Heatmap skips target identification and display enrichment while preserving ordinary RUM and Replay recording; pair with `ft-session-replay >= 0.1.9` to also skip transparent binding nodes. Fixed invalid resource lookups for runtime-generated View IDs.
9. Added enum-based device metric configuration through `FTRUMConfig.setDeviceMetricsMonitorTypes(...)`; deprecated the bit-mask overloads while preserving compatibility. Fixed device metric tasks remaining scheduled after Views end, are replaced, or the SDK shuts down.
10. Fixed repeated Application startup hooks resetting cold-start measurement and missing cold-start Actions when the first resumed Activity does not draw. A later resumed Activity can complete the same startup measurement once. Added `app_launch_type=foreground_and_background` when a foreground-origin cold start enters the background before its first draw; background-origin starts retain `background`.
11. Shortened the next startup's first automatic upload wait from 10 seconds to 2 seconds after an automatically captured Java crash or live Native crash callback within the first 5 seconds of SDK installation. The marker is consumed once at the next installation; subsequent intervals and retries are unchanged.
12. Fixed View `time_spent` after Java/native Crash or recovered fatal ANR, and lifecycle handling when UI is hosted by another foreground process in the application. Historical ANR duration excludes time after process death.
13. Fixed SQLite View attribute updates for non-numeric-leading View IDs and preserved calculated INV after predecessor eviction from bounded View history.
14. Added default-off SDK self-monitoring hooks for storage, backlog, upload batches, filtering, retries and HTTP outcomes, with body byte accounting for OkHttp and HttpURLConnection. Added the `ft-diagnostics-api:0.1.0` runtime dependency; optional `ft-diagnostics:0.1.0` provides local collection without automatic diagnostic uploads. Direct AAR integrations must also include the API AAR.
15. Fixed compressed Log/RUM uploads with diagnostics enabled by finishing compression without closing the caller's request sink. Aligned battery receiver export flags with Android API levels, retaining legacy registration below API 26.

---
# agent 1.7.6-beta01
1. Same as version 1.7.6-alpha09.

---
# agent 1.7.6-alpha09
1. Fixed Native RUM sampling metadata after remote configuration updates: newly written records report the effective `session_sample_rate`, `session_on_error_sample_rate`, `session_replay_sample_rate`, and `session_replay_on_error_sample_rate` as percentages in 0–100, including fractional values and explicit zero. Replay fields are included when Replay is initialized. Existing serialized records and Browser-owned WebView sampling fields retain their values; internal sampling and legacy configuration APIs continue to use 0–1 probabilities.
2. Fixed page device metric tasks remaining scheduled after a RUM View ends. Ended and replaced View tasks are cancelled and removed from the metrics queue, in-flight samples cannot schedule again after cancellation, and SDK shutdown cancels all remaining View monitors.
3. Fixed repeated Application startup hooks overwriting the first Application timestamp and initial cold-start classification, and missing cold-start Actions when the first resumed Activity does not draw (including NoDisplay routing Activities). Later resumed Activities can complete the same startup measurement once without resetting its origin. Pending listeners are released when an Activity pauses or is destroyed and after startup completes; delayed draw callbacks use the current RUM Action configuration.
4. Added cold-start Action `app_launch_type=foreground_and_background` for foreground-origin startup that enters the background before its first draw completes, so time spent waiting in the background is not classified as a foreground-only launch. Background-origin startup retains `background`, including when it later enters the foreground to draw. State tracking continues while the first-draw listener is pending and stops when the cold-start measurement completes; subsequent transitions do not change a delayed startup report. Hot-start Actions and duration calculation remain unchanged.
5. Shortened the next startup's first automatic upload wait from 10 seconds to 2 seconds after an automatically captured Java crash or live Native crash callback within 5 seconds (inclusive) of the first SDK installation in the process. The marker is consumed at the next SDK installation even when uploading is disabled or unavailable; subsequent upload intervals and retries are unchanged, and another early crash creates a new marker.
6. Added synchronous `FTWebViewJavascriptBridge.getVisitorid()` for Browser RUM 3.3.16 full/slim bundles to reuse the native Visitor ID after WebView host validation. Reads share native TTL, reset and storage fallback behavior; disabled or stopped native Visitor ID returns null so Web retains its own fallback. Older Browser SDKs retain their existing behavior, and Browser 3.3.16 falls back to its own ID on older Android SDKs without this method. Existing bridge methods and Replay capabilities are unchanged; native WebView RUM handling preserves Browser-owned Visitor IDs.
7. Added interval-based `app_state` fields to View, Resource and LongTask events, using bounded process-local foreground/background history and original event timing. Automatic Views close at the background boundary and ignore stops from replaced owners; explicit View load origins are supported by `onCreateView(viewName, loadTime, loadStartTime)`.
8. Added `session_start_reason` to native RUM events, preserving the owning Session reason through delayed Resource completion, View/Action persistence and historical ANR recovery. Existing cached data without this metadata reports `unknown`.
9. Added `startView(viewName, property, ViewTrackingType)` and `stopView(viewId, property)` for framework integrations. Automatic Views and their active Actions close at the same boundary; delayed stops for earlier View IDs are ignored. Manual and legacy View APIs retain caller-controlled lifecycles. Load origins require a positive duration and a timestamp before View start.
10. Added native View `network_settled_time` and `interaction_to_next_view_time` (INV) in nanoseconds. By default, initial Resources starting strictly before 100 ms from View start must all finish (successful Resource/Error writes contribute; discarded events only release pending state); the result freezes when the View stops. OkHttp initial requests register and capture their owning View/Session at request dispatch, before waiting for a response. Slow initial requests keep the metric unset until accepted completion; response-body completion contributes to the end time, and abandoned requests are released when callbacks/interceptors throw. Pending requests do not move to the next View, and intake exclusions and filtered-event handling are preserved. INV links the preceding View's last accepted `click` Action, including SDK back-key events (`action_type=click`, `action_name=back`), to the new View start, with a default interval greater than zero and strictly less than 3 seconds. Other Action types cannot replace the last eligible interaction. Ordinary Actions use their start time; explicitly stopped waiting Actions use their stop time. Synthetic launch/background context Views are excluded from navigation history so cold-start clicks remain linked to the next page. Metrics persist in existing View attributes for SQLite and file storage without a schema version change.
11. Fixed SQLite View attribute updates being skipped when a View ID starts with a non-numeric character. Attribute updates now match the ID directly, keeping timing metrics and other View metadata consistent with file storage.
12. Added `FTRUMConfig.setInitialResourceIdentifier(...)` and `setLastInteractionIdentifier(...)` for custom native View timing rules, with immutable timing contexts. `FTTimeBasedInitialResourceIdentifier` and `FTTimeBasedInteractionIdentifier` accept positive thresholds in milliseconds, defaulting to 100 ms and 3000 ms respectively, with exclusive upper boundaries. Custom rules replace these default windows. Passing null to `setLastInteractionIdentifier(...)` disables automatic INV; `setInitialResourceIdentifier(...)` requires a non-null rule, and a rule that always returns false disables network settled time. Strategies are captured at RUM initialization, ordinary callback failures reject only the affected metric contribution, and INV decisions are cached per candidate/next-View pair. Resource selection runs at SDK registration using original timing origins; OkHttp registers at request dispatch, while other integrations may register at a different time. Existing event collection, storage schema and default timing semantics are preserved.
13. Fixed an already calculated INV being cleared after its preceding View was evicted from the bounded history. Cached results now survive predecessor eviction; a later rejected candidate can still invalidate the result while its source remains in history.
14. Preserve platform-owned HTTP/HTTPS URLConnection redirects, connection reuse, proxy/authentication handling and cancellation. URLConnection Visitor ID header injection is deliberately not supported because the public API cannot safely filter each redirect without replacing transport behavior. Existing Resource/Trace observation remains available, without the request-level Visitor ID binding introduced by SDK-managed redirects. Other native RUM Visitor ID fields and OkHttp Visitor ID injection are unchanged.
15. Retain binary-compatible `FTURLConnectionInstrumentation.openConnection(URL[, Proxy])` and `wrap(URLConnection, Proxy)` entry points for Plugin 1.3.9-alpha02. They observe the original connection only and never reopen redirected requests. Enabling Visitor ID alone does not wrap URLConnections or change request headers.

---
# agent 1.7.6-alpha08
1. Fixed Log/RUM upload failures when request compression and SDK diagnostics are both enabled. Compression now finishes without closing the caller's request sink, and failures while finalizing compressed output propagate to the upload caller.

---
# agent 1.7.6-alpha07
1. Added default-off SDK self-monitoring hooks for SQLite/file storage writes and cleanup, observed backlog, upload batch selection, filtering, retries, and SDK HTTP request outcomes.
2. Added HTTP body byte accounting for OkHttp and HttpURLConnection. OkHttp counts encoded bodies at the network interceptor boundary; HttpURLConnection counts application-visible stream bytes. Headers and transport overhead are excluded.
3. Added the `ft-diagnostics-api:0.1.0-alpha01` runtime dependency. Enable local collection with the optional `ft-diagnostics:0.1.0-alpha01` component; existing SDK configuration and business upload behavior are preserved, and diagnostics are not uploaded automatically. Direct AAR integrations must also include the API AAR.

---
# agent 1.7.6-alpha06
1. Aligned BatteryPowerWatcher broadcast registration with Datadog: explicitly pass RECEIVER_NOT_EXPORTED on API 33+ and the compatibility flag value on API 26–32, retaining legacy registration below API 26. Native non-exported enforcement is available on API 33+.
2. Fixed RUM View `time_spent` remaining zero after Java/native Crash or recovered fatal ANR, including startup and background fallback Views. Historical ANR duration is derived from the system exit timestamp without counting time after process death.

---
# agent 1.7.6-alpha05
1. Added `FTRUMConfig.setSessionOnErrorSamplingRate(float)` (0–100, default 0) and matching getter. Deprecated the old 0–1 error-session accessors while retaining compatibility; explicit new settings take precedence regardless of setter order.
2. Added percentage remote keys `sessionOnErrorSamplingRate`, `sessionReplaySamplingRate`, and `sessionReplayOnErrorSamplingRate`, plus percentage callback setters/getters for all six sampling fields. Fractional percentages and explicit zero are supported; invalid new remote values ignore that field without falling back to its legacy alias.
3. Added Replay runtime percentage APIs and preserved remote-over-local priority with new Replay configs, including cached remote configuration. The new Replay config APIs require `ft-session-replay >= 0.1.9-alpha05`; older optional Replay modules remain supported through the legacy bridge.

---
# agent 1.7.6-alpha04
1. Added float percentage APIs `setSessionSamplingRate`, `setLogSamplingRate`, and `setTraceSamplingRate` (0–100, default 100). Deprecated `setSamplingRate`/`getSamplingRate` while retaining 0–1 units. Explicit new settings win regardless of setter order.
2. Added matching remote keys with fractional percentages and zero support; remote configuration retains priority over local settings. Invalid new remote values ignore that field without falling back to its legacy alias.
3. Added opt-in `FTVisitorIdConfig` through `FTRUMConfig.setVisitorIdConfig(...)`, `FTSdk.resetVisitorId()`, and automatic/manual OkHttp integration via `FTVisitorIdInterceptor.install(...)`. A non-null valid configuration enables Visitor ID; omitted/null configuration disables it, with no separate enabled flag. Visitor headers are independent of RUM/Trace sampling, use a fixed 24-hour default TTL, persist in process-scoped SharedPreferences and fall back to a stable in-memory ID when persistence fails.
4. Added same-origin URL prefix matching, regular-expression/callback matching, reserved-header validation, configured intake-endpoint and custom URL exclusion and redirect protection. Native RUM `visitor_id` uses an event/request snapshot protected from ordinary contexts so an in-flight reset does not change the Resource or associated network Error ID. Final `DataModifier`/`LineDataModifier` hooks may rewrite or omit the reported ID, aligned with Web `beforeSend`; Native contexts do not overwrite Browser Visitor IDs.
5. Added `FTRUMConfig.setDeviceMetricsMonitorTypes(DeviceMetricsMonitorType...)` and `setDeviceMetricsMonitorTypes(DetectFrequency, DeviceMetricsMonitorType...)` for enum-based device metric selection. Calls replace the selection, preserving the collection interval unless a frequency is supplied; no metric arguments disable device metrics. Null arguments are rejected without changing the configuration. Deprecated both `setDeviceMetricsMonitorType(int, ...)` bit-mask overloads in favor of the new enum-based methods, retaining their existing behavior for compatibility.
6. Added `FTRUMConfig.setEnableHeatMap(boolean)` as an initialization-only fallback switch, disabled by default. Disabling skips Heatmap touch target lookup, Action attributes, automatic RUM display enrichment and Replay permanent ID resolution before resource-name/path/hash calculation. Ordinary RUM and replay recording remain available. Existing Heatmap users must explicitly opt in; use `ft-session-replay >= 0.1.9-alpha04` to also skip transparent binding nodes.

---
# agent 1.7.6-alpha03
1. Added opt-in HTTP/HTTPS URLConnection RUM Resources through `FTRUMConfig.setEnableHttpURLConnectionResource(true)`, together with the existing Resource master switch. Requires `ft-plugin >= 1.3.9-alpha01` for automatic `URL.openConnection()` / `openConnection(Proxy)` wrapping.
2. Added transparent connection/stream delegation, error-stream accounting, unique completion, bounded idle cleanup and shutdown isolation. URLConnection metrics report observed bytes and total duration; unobservable network phases and connection reuse are omitted. No request/response bodies are collected. Automatic Trace propagation follows `FTTraceConfig.setEnableAutoTrace(true)`, the configured Trace type and sampling rate; `setEnableLinkRUMData(true)` links the propagated `trace_id` / `span_id` to the Resource.
3. Existing OkHttp collection is unchanged. Known `okhttp-urlconnection` 3.12.13 adapter types are excluded from outer collection; unknown adapters are not guaranteed to deduplicate. See the root README for integration and coverage boundaries.
4. Avoided repeated invalid resource lookups and Android `Invalid ID` errors when Session Replay or Heatmap Action target identification encounters runtime-generated View IDs. Existing permanent ID paths and hashes are preserved.

---
# agent 1.7.6-alpha02
1. Added `SessionReplayManager.saveExternalImageResourceV2(...)` for framework and engine recorders to encode WebP images within a maximum frame byte budget and report acceptance, resource identifier, encoded size, and dimensions; requires `ft-session-replay >= 0.1.9-alpha02`.
2. Fixed RUM lifecycle handling when UI is hosted by another foreground process in the same application, preventing the SDK main process from entering the background prematurely.

---
# agent 1.7.6-alpha01
1. Added generic external Session Replay integration APIs for framework and engine recorders to reuse RUM context, segment storage, image resources, and replay metadata while dynamically coordinating native recorder ownership; the Flutter-specific APIs remain available as deprecated compatibility aliases. Requires `ft-session-replay >= 0.1.9-alpha01` for dynamic recorder ownership.

---
# agent 1.7.5
1. Added OkHttp WebSocket handshake RUM Resource collection through `FTRUMConfig.setEnableTraceUserResource(true)`. With `ft-plugin >= 1.3.8`, calls can be collected automatically; without Plugin instrumentation, use `FTWebSocket.newWebSocket(...)` or `FTWebSocket.wrap(...)`. Added `resource_type=websocket`, `resource_websocket_collection_level=handshake`, and `resource_websocket_handshake_state` (`success`, `rejected`, or `failed`).
2. Fixed cold-start Action `app_launch_type` classification when a background component starts before the first Activity, and excluded device deep-sleep time from cold-start duration.
3. Added `FTRUMConfig.setIssueDataProvider(...)` to attach custom fields to automatically collected Crash and ANR RUM Errors, including recovered historical ANRs.
4. Added fatal ANR recovery on Android 11 (API 30) and above for `FTRUMConfig.setEnableTrackAppANR(true)`, reporting the ANR after a later process start with its original RUM View context. Android 10 and below continue to use live watchdog/native ANR collection; non-fatal live ANRs are not collected on Android 11 and above.
5. Fixed duplicate watchdog ANR reporting within one SDK lifecycle and delayed detector shutdown when `FTSdk.shutDown()` is called.
6. Added WebView Browser Log collection through `FTLoggerConfig.setEnableWebViewLog(true)`, including log filtering, caching and upload, `FTLoggerConfig.setEnableLinkRumData(...)` RUM correlation, and remote `logEnableWebViewLog` support.
7. Improved WebView host configuration with `FTSDKConfig.setAllowWebViewHost(...)` for both WebView RUM and Log collection, and deprecated `FTRUMConfig.setAllowWebViewHost(...)`.
8. Fixed a memory leak where WebView Session Replay retained destroyed WebViews and Activities after replay stopped.

---
# agent 1.7.5-beta02
1. Added `FTWebSocket.newWebSocket()` and idempotent `FTWebSocket.wrap()` APIs for explicit OkHttp WebSocket handshake Resource collection without Plugin instrumentation, sharing the same collection core and duplicate protection as the Plugin path.

---
# agent 1.7.5-beta01
1. Added opt-in Browser Logs SDK collection through `FTWebViewJavascriptBridge` with `FTLoggerConfig.setEnableWebViewLog`, native Log sampling/filtering/cache/upload handling, WebView RUM-aligned native tags and `setEnableLinkRumData` control, shared WebView host configuration through `FTSDKConfig.setAllowWebViewHost`, and remote `logEnableWebViewLog` support.

---
# agent 1.7.5-alpha01
1. Added automatic OkHttp WebSocket handshake RUM Resource collection through `ft-plugin` `newWebSocket()` instrumentation, emitting `resource_type=websocket`, `resource_websocket_collection_level=handshake`, and `resource_websocket_handshake_state` with `success`, `rejected`, or `failed`; requires `ft-plugin >= 1.3.8-alpha01`.
2. Fixed concurrent WebSocket handshakes sharing a Resource ID and emitting duplicate Resources or invalid Download/Transfer timing phases.
3. Fixed cold-start `app_launch_type` classification when a background component starts the process long before the first Activity.
4. Aligned cold-start duration calculation with the uptime clock so device deep sleep is not counted as launch work.
5. Added `FTRUMConfig.setIssueDataProvider(FTIssueDataProvider)` and `FTIssueDataProvider.provideAdditionalFields(FTIssueInfo)` to attach validated custom fields to automatically collected Java/native Crash and watchdog/native ANR RUM Errors, including historical native dump context.
6. Added API 30+ fatal ANR recovery through `ApplicationExitInfo`, with persisted historical RUM View association and multi-process effectively-once deduplication across DB, File, and Shadow storage modes.
7. Fixed Java watchdog ANR detection so it rearms after the main thread recovers and exits promptly during SDK shutdown.
8. Fixed WebView Session Replay slot callbacks retaining destroyed WebViews and Activities while preserving Native View rebind handling.
9. Added opt-in Browser Logs SDK collection through `FTWebViewJavascriptBridge` with `FTLoggerConfig.setEnableWebViewLog`, native Log sampling/filtering/cache/upload handling, WebView RUM-aligned native tags and `setEnableLinkRumData` control, shared WebView host configuration through `FTSDKConfig.setAllowWebViewHost`, and remote `logEnableWebViewLog` support.

---
# agent 1.7.4
1. Added experimental Android RUM Heatmap support with `display`, `action_position`, and `action_target`; element association requires `ft-session-replay >= 0.1.7`.
2. Fixed locale-sensitive parsing and improved custom log console fault tolerance.

---
# agent 1.7.4-beta01
1. Same as 1.7.4-alpha02

---
# agent 1.7.4-alpha02
1. Fixed WebView RUM container association so Session Replay prefers the View currently bound to the WebView slot instead of a stale Native View captured during initialization.
2. Fixed RUM Heatmap action target generation for Toolbar menu items, Dialog buttons and list rows, RadioGroup selections, and TabHost clicks so actions bind to the actual replay View and include relative click positions when available.

---
# agent 1.7.4-alpha01
1. Fixed locale-sensitive string handling under languages such as Turkish, preventing custom log console printing from crashing when log status values such as `info` are normalized.
2. Improved custom log console printing fault tolerance so null or unexpected log status values and property string conversion failures no longer interrupt log collection.
3. Replaced default-locale case conversion and formatting in SDK-related paths with locale-stable handling to keep environment names, trace IDs, trace types, filters, and enum parsing consistent across device languages.

---
# agent 1.7.3
1. Added `FTSdk.setAutoSync(boolean)` to dynamically enable or disable automatic cached data synchronization after SDK initialization.
2. Fixed `FTLoggerConfig.setLogLevelFilters` handling so `warn` and `warning` log level filters are treated equivalently.
3. Fixed native crash and ANR logcat settings so `nativeCrashLogCatSetting` is applied to native crash reports and `anrCrashLogCatSetting` is applied to ANR reports.
4. Optimized startup cache count initialization and file-backed cache size refresh to avoid blocking the main thread during SDK startup.
5. Optimized file-backed cache size tracking with persisted incremental metadata, improving cache-limit accuracy and write performance for larger FileStore caches.
6. Reduced RUM cache-policy lock contention when total cache-size limiting is enabled, improving high-concurrency FileStore write stability.
7. Improved remote configuration log readability so array fields such as `rumAllowWebViewHost` and `logLevelFilters` print their actual values.

---
# agent 1.7.3-beta01
1. same as 1.7.3-alpha01

---
# agent 1.7.3-alpha01
1. Added `FTSdk.setAutoSync(boolean)` to dynamically enable or disable automatic cached data synchronization after SDK initialization.
2. Fixed `FTLoggerConfig.setLogLevelFilters` handling so `warn` and `warning` log level filters are treated equivalently.
3. Fixed native crash and ANR logcat settings so `nativeCrashLogCatSetting` is applied to native crash reports and `anrCrashLogCatSetting` is applied to ANR reports.
4. Optimized startup cache count initialization and file-backed cache size refresh to avoid blocking the main thread during SDK startup.

# agent 1.7.2
1. Added DataKit-compatible data filtering for Logging and RUM data, enabled by default and configurable with `FTSDKConfig.setEnableDataFilter(false)`.
2. Added `FTSDKConfig.setDataFilters` to configure local filter rules and the remote filter pull interval; filters run after `LineDataModifier` and before local cache writes.
3. Added generic cache size limit APIs, including `FTSDKConfig.enableLimitWithCacheSize`, `FTSDKConfig.setCacheDiscard`, and `CacheDiscard`; the previous `enableLimitWithDbSize` and `setDbCacheDiscard` APIs remain compatible but are deprecated in favor of the new APIs.
4. Added file-backed cache support for sync cache and RUM aggregate data, with a migration path for existing cache data.
5. Removed the hard dependency from `ft-sdk` to `ft-session-replay`, so apps that do not enable Session Replay no longer need to add the `ft-session-replay` dependency.
6. Added `app_launch_type` to cold-start Action data to distinguish foreground and background launches.
7. Added real RUM fallback View data for `ApplicationLaunch`, `BackgroundView`, and `RootView`, so startup, background, and RUM events without a foreground View can be associated with a random `view_id`.
8. Optimized data synchronization to prioritize RUM data and isolate retry/backoff state by data type, reducing cases where log synchronization affects RUM data reporting.
9. Fixed custom Resource properties potentially overriding the SDK-calculated `duration`, and clamped fallback duration values to be non-negative.
10. Fixed Session Replay upload retry handling and upload URL validation to avoid repeated uploads to invalid endpoints and apply backoff to retryable failures.

# agent 1.7.2-beta01
1. Fix data filter polling and file cache migration

# agent 1.7.2-alpha03
1. Added DataKit-compatible data filtering for Logging and RUM, enabled by default through `FTSDKConfig.setEnableDataFilter`, with local rules via `setDataFilters` and remote filter pulls scheduled by the server `pull_interval` with a 10-second SDK fallback.
2. Applied data filters after `LineDataModifier` and before local cache writes, and aligned supported filter operators with `in`, `not in`, `match`, and `not match`.
3. Optimized data synchronization to prioritize RUM data over logs and isolate retry/backoff state by data type, reducing cases where log uploads delay RUM synchronization.
4. Added real RUM fallback View data for `ApplicationLaunch`, `BackgroundView`, and `RootView` contexts, so startup, background, and orphan RUM events use random View IDs backed by View summary records.
5. Fixed RUM Resource duration handling so custom Resource properties no longer override SDK-calculated duration values, and invalid fallback durations are clamped to non-negative values.
6. Fixed Session Replay upload retry handling and upload URL validation so retryable failures back off correctly and invalid upload endpoints do not trigger repeated upload attempts.
7. Fixed DataKit filter bypass marking so cached rows are rechecked by the current SDK-supported remote filter config before Datakit uploads send `disable_filter=true`.

---
# agent 1.7.2-alpha02
1. Replaced remaining JetBrains nullability annotations in core SDK code with AndroidX annotations to keep Android integration signatures consistent and avoid redundant annotation references.

---
# agent 1.7.2-alpha01
1. Added opt-in file-backed storage for sync cache and RUM aggregate data, with file cache size enforcement and a shadow-write migration path.
2. Added generic cache size configuration APIs, including `enableLimitWithCacheSize`, `setCacheDiscard`, and `CacheDiscard`, while keeping the previous DB cache APIs deprecated for compatibility.
3. Made Session Replay optional for `ft-sdk`, allowing apps to use the core SDK without adding `ft-session-replay` to the classpath.
4. Added `app_launch_type` to cold-start launch actions to distinguish foreground and background app starts.
5. Added exponential backoff for ignored `403` and `429` data synchronization responses while preserving the existing cache cleanup behavior.

---
# agent 1.7.1
1. Added `view_long_task_rate` to View RUM metrics. The value is calculated from total LongTask duration divided by View duration, and is capped at `1`.
2. Added `foreground_crash_free_duration` and `background_crash_free_duration` to crash RUM Error metrics, and aligned pre-crash/native crash reporting with foreground/background duration snapshots.
3. Added Resource network snapshot fields, including `network_available`, `network_validated`, `network_downlink_kbps`, `network_uplink_kbps`, and `network_signal_strength`.
4. Enabled compression by default for SDK data synchronization. Use `FTSDKConfig.setCompressIntakeRequests(false)` to disable compression when needed.
5. Corrected dependency version constraints between `ft-sdk` and Session Replay modules to improve integration compatibility checks.

---
# agent 1.7.1-beta01
1. fix: correct dependency version constraint with ft-sdk and replay
2. Enabled compression by default for SDK data synchronization 

---
# agent 1.7.1-alpha02
1. fix: correct dependency version constraint with ft-sdk and replay

---
# agent 1.7.1-alpha01
1. Added `view_long_task_rate` to View RUM metrics. The value is calculated from total LongTask duration divided by View duration, and is capped at `1`.
2. Optimized View LongTask summary refresh timing to reduce the chance of stale View data overwriting newer `view_long_task_rate` values.
3. Added Android test coverage for `view_long_task_rate` calculation and upper-bound behavior.
4. Added `foreground_crash_free_duration` and `background_crash_free_duration` to crash RUM Error metrics, and aligned pre-crash/native crash reporting with foreground/background duration snapshots.
5. Added Resource network snapshot fields, including `network_available`, `network_validated`, `network_downlink_kbps`, `network_uplink_kbps`, and `network_signal_strength`.

---
# agent 1.7.0
1. Added Session Replay capabilities, including WebView Session Replay, DCloud WebView support, and full-snapshot keyframe support for WebView containers.
2. Added Session Replay and RUM context association, allowing WebView containers to be linked with the context of loaded HTML content.
3. Added Session Replay error sampling support and enabled dynamic Session Replay control through remote configuration.
4. Added image resource upload support for Session Replay, along with parameter passing and synchronization updates for userAgent and appVersion.
5. Optimized Session Replay initialization, frame completion during sharding, frame generation and consumption, delayed writes, and disk write limits to improve recording and synchronization stability.
6. Fixed issues involving WebView data loss, handling of invisible WebView states, blank playback caused by writes occurring too early, synchronization failures on lower OkHttp versions, and recording failures caused by bitmap recycling.
7. Fixed crashes caused by calling certain view methods before layout completion, improving overall stability and compatibility.

---
# agent 1.7.0-beta01
1. Same as 1.7.0-alpha41

---
# agent 1.7.0-alpha41
1. merge from ft-sdk 1.6.17

---
# agent 1.7.0-alpha40
1. Added image resource upload logic for Session Replay.
2. ft-session-replay:>=0.1.3-alpha14

---
# agent 1.7.0-alpha39
1. merge from ft-sdk 1.6.17-alpha02
2. Prevent crashes caused by calling methods like TextView.getTotalPaddingTop()
   before the UI layout is fully completed.
3. Added Session Replay support to remote configuration.
4. ft-session-replay:>=0.1.3-alpha13

---
# agent 1.7.0-alpha38
1. Added compatibility for OkHttp 3.12.0 and lower versions, and fixed the issue
   where replay data could not be synchronized on these older versions.

---
# agent 1.7.0-alpha37
1. ft-session-replay:>=0.1.3-alpha12
2. Fixed the issue where enabling ErrorSampleRate caused key playback data to be lost in WebView
3. Optimized the logic for handling replay data when the WebView is not visible

---
# agent 1.7.0-alpha36
1. ft-session-replay:>=0.1.3-alpha11
2. Optimized the linkView frame completion process during Replay data sharding.

---
# agent 1.7.0-alpha35
1. ft-session-replay:>=0.1.3-alpha10
2. Optimized frame generation and consumption logic.
3. Fixed the issue where recording failed due to bitmap recycling.

---
# agent 1.7.0-alpha34
1. merge from ft-sdk 1.6.15-alpha09
2. ft-session-replay:>=0.1.3-alpha08
3. Added full snapshot keyframe Session Replay support for the WebView container

---
# agent 1.7.0-alpha33
1. merge from ft-sdk 1.6.15-alpha07, 1.6.15-alpha08
2. ft-session-replay:>=0.1.3-alpha07
3. Increased the disk write limit for Session Replay
4. Added RUM Session Replay context association feature,
   and associated the WebView container with the context of the loaded HTML.

---
# agent 1.7.0-alpha31
1. Added config validation for the WebView Session Replay feature

---
# agent 1.7.0-alpha30
1. merge from ft-sdk 1.6.15-alpha06

---
# agent 1.7.0-alpha29
1. Delayed write for WebView Session Replay data.
2. ft-session-replay:>=0.1.3-alpha06

---
# agent 1.7.0-alpha28
1. Fixed the issue where obtaining write too early caused WebView Session Replay to be blank, and added log output.
2. ft-session-replay:>=0.1.3-alpha05

---
# agent 1.7.0-alpha27
1. resolve missing container data with RUM data
2. ft-session-replay:>=0.1.3-alpha04
---
# agent 1.7.0-alpha26
1. Merge ft-sdk 1.6.15-alpha04
2. Session replay support DCloud WebView
3. ft-session-replay >= 0.1.3-alpha03

---
# agent 1.7.0-alpha25
1. Merge ft-sdk 1.6.15-alpha03

---
# agent 1.7.0-alpha24
1. Merge ft-sdk 1.6.15-alpha01

---
# agent 1.7.0-alpha23
1. Webview Session Replay support, ft-session-replay >= 0.1.3-alpha01

---
# agent 1.7.0-alpha22
1. Merge ft-sdk 1.6.14

---
# agent 1.7.0-alpha21
1. Merge ft-sdk 1.6.13

---
# agent 1.7.0-alpha20
1. Merge ft-sdk 1.6.12

---
# agent 1.7.0-alpha19
1. Support for ft-session-replay error sampling feature

---
# agent 1.7.0-alpha18
1. Merge ft-sdk 1.6.11

---
# agent 1.7.0-alpha17
1. Merge ft-sdk 1.6.11-alpha02

---
# agent 1.7.0-alpha16
1. Merge ft-sdk 1.6.10 version

---
# agent 1.7.0-alpha15
1. Adapt to replay_0.1.1-alpha01 changes

---
# agent 1.7.0-alpha14
1. Change userAgent display rules
2. Merge ft-sdk 1.6.10-alpha02
3. Integrate Session Replay sync requests into ft-sdk

---
# agent 1.7.0-alpha13
1. Add userAgent and appVersion parameters passed to Session Replay

---
# agent 1.7.0-alpha12
1. Merge ft-sdk 1.6.9
2. X-Pkg-Id Session Replay data sync tracking adaptation

---
# agent 1.7.0-alpha11
1. Merge ft-sdk 1.6.9-beta02

---
# agent 1.7.0-alpha10
1. Merge ft-sdk 1.6.9-alpha01

---
# agent 1.7.0-alpha09
1. Merge and update features from ft-sdk 1.6.3 to 1.6.8

---
# agent 1.7.0-alpha08
1. Merge and update features from ft-sdk 1.6.1 and 1.6.2

---
# agent 1.7.0-alpha06
1. Add default configuration for session replay addExtensionSupport

---
# agent 1.7.0-alpha05
1. Adapt to session replay delayed initialization scenarios

---
# agent 1.7.0-alpha04
1. Optimize view and resource session_has_replay display rules

---
# agent 1.7.0-alpha03
1. Adjust sdk package information display rules
2. Correct session_has_replay display rules

---
# agent 1.7.0-alpha02
1. Support for enabling session replay recording feature

---
# agent 1.6.17
1. Fixed an issue introduced in version 1.6.16 where remote dynamic configuration did not take effect on first load.
2. Added `TraceContext` and `TraceContext.Simple` for custom trace header handling.
   Override `HeaderHandler.getTraceContext(Request)` to provide headers,
   traceId and spanId in one call. Fully backward compatible with existing `getTraceHeader`
   `getTraceID`/`getSpanID` implementations.
3. Support dynamic update of transmission endpoint with `FTSdk.setDatakitUrl(url)`,
   `FTSdk.setDatawayUrl(datawayUrl,clientToken)`

---
# agent 1.6.17-beta01
1. Same as 1.6.17-alpha03

---
# agent 1.6.17-alpha03
1. fix remote config fetch result handling

---
# agent 1.6.17-alpha02
1. Added `TraceContext` and `TraceContext.Simple` for custom trace header handling. 
  Override `HeaderHandler.getTraceContext(Request)` to provide headers, 
  traceId and spanId in one call. Fully backward compatible with existing `getTraceHeader` 
  `getTraceID`/`getSpanID` implementations.
2. Added `TraceContext.Simple.fromTraceType()` to extract traceId/spanId from headers 
 by TraceType (`DDTRACE`, `ZIPKIN_MULTI_HEADER`, `ZIPKIN_SINGLE_HEADER`, `TRACEPARENT`, `JAEGER`, `SKYWALKING`). 
 Use `new TraceContext.Simple(headers, traceId, spanId)` for custom traceId/spanId.
3. Removed redundant remote condition callbacks.
4. Support dynamic update of transmission endpoint

---
# agent 1.6.17-alpha01
1. Optimized View Action data generation rules.

# agent 1.6.16
1. Added illegal character filtering for globalContext and property keys.
2. Extended `resource_type` support to include image, media, font, CSS, JS, native.
3. Support customizable configuration of remote variables.
4. Resource added `resource_http_protocol`, `resource_request_size`, `resource_connection_reuse`.
5. Refined cold start timing by adding `app_pre_application_init_time`,
`app_application_init_time`, and `app_first_frame_init_time`.
6. Added compatibility for OkHttp 3.12.+
7. Fix the incorrect start time of Resource requests.
8. Fix an occasional null pointer issue when retrieving actions and views during SDK shutdown.
9. Optimize error stack formatting and fix incorrect line breaks in certain scenarios.
10.	Limited long task detection while the app is in the background.
11. Optimized the session refresh mechanism while the app is in the background.
12. Optimize nano duration calculation in Action, View and Resource.

---
# agent 1.6.16-beta01
1. Optimized handling of illegal characters in globalContext
2. Fixed incorrect `resource_connection_reuse handling` and improved null handling 
    for `resource_http_protocol`.

---
# agent 1.6.16-alpha01
1. Limited long task detection while the app is in the background.
2. Optimized the session refresh mechanism while the app is in the background.
3. Added compatibility for OkHttp 3.12.0 and lower versions
4. Added illegal character filtering for globalContext and property keys.
5. Optimized the error stack format.
6. Extended `resource_type` support to include image, media, font, CSS, JS, native.
7. Optimize nano duration calculation in Action 、View and Resource.
8. Fix the incorrect start time of Resource requests.
9. Support customizable configuration of remote variables.
10. Prevented View actions from causing null exceptions. Optimized HashMap-to-JSON conversion.
11. Resource added `resource_http_protocol`, `resource_request_size`, `resource_connection_reuse`
12. Refined cold start timing by adding `app_pre_application_init_time`, `app_application_init_time`,
   and `app_first_frame_init_time`.

---
# agent 1.6.15
1. Optimized the FPS monitoring mechanism by stopping detection when the app is in the background.
2. Optimized the output of long logs more than 4K
3. Optimized the generation of resource, long task, and error with View data.
4. Improved the view generation rate and merged data with the same view_id.
5. remove ActivityLifecycleCallbacks limit in child process
6. Fixed the occasional issue where View data updates were lost.
7. Fixed the issue where asynchronous network requests caused abnormal session refresh.
8. Fixed the issue where reinitialization after SDK shutdown could not trigger idle shutdown.
---
# agent 1.6.15-beta01
1. Same as agent 1.6.15-alpha10
2. Fixed pending_resource_count in Action and View metrics

---
# agent 1.6.15-alpha10
1. Optimized the FPS monitoring mechanism by stopping detection when the app is in the background.

---
# agent 1.6.15-alpha09
1. Fixed the issue where reinitialization after SDK shutdown could not trigger idle shutdown.

---
# agent 1.6.15-alpha08
1. Fixed the issue above ft-sdk:1.6.15-alpha04 where data retransmission caused data field loss.

---
# agent 1.6.15-alpha07
1. Ensure FPS is started from the main thread
2. Optimized the output of long logs more than 4K
3. Added resource_id to network error types for data correlation.

---
# agent 1.6.15-alpha06
1. remove ActivityLifecycleCallbacks limit in main process

---
# agent 1.6.15-alpha05
1. Fix view and action error of status

---
# agent 1.6.15-alpha04
1. Fixed the issue where asynchronous network requests caused abnormal session refresh.
2. Optimized the generation of resource, long task, and error with View data.
3. Improved the view generation rate and merged data with the same view_id.

---
# agent 1.6.15-alpha03
1. WebView data collection supports Tencent X5

---
# agent 1.6.15-alpha02
1. Added background field to error_situation

---
# agent 1.6.15-alpha01
1. Fixed the incorrect way of retrieving the cursor count.

---
# agent 1.6.14
1. Using ContentProvider to optimize compatibility issues in high-load multi-process data collection scenarios.
2. Removed the `android.permission.READ_PHONE_STATE` declaration from the SDK AndroidManifest;
   integrators need to add it themselves based on actual requirements.
3. The child process only performs data collection and does not handle data synchronization.
4. Added `x-client-timestamp` http header for time correction.

---
# agent 1.6.14-beta03
1. The child process only performs data collection and does not handle data synchronization.

---
# agent 1.6.14-beta02
1. Fixed scenarios where operations were not performed through the main process.
2. Optimized batch write and delete scenarios.

---
# agent 1.6.14-beta01
1. Same as agent 1.6.14-alpha02

---
# agent 1.6.14-alpha02
1. Protect ContentProvider query operations with try-catch
   and fix the issue where SQL LIMIT was not taking effect.

---
# agent 1.6.14-alpha01
1. Using ContentProvider to optimize compatibility issues in high-load multi-process data collection scenarios.
2. Removed the `android.permission.READ_PHONE_STATE` declaration from the SDK AndroidManifest;
   integrators need to add it themselves based on actual requirements.
3. Added `x-client-timestamp` http header for time correction.

---
# agent 1.6.13
1. Added `FTRUMConfig.setActionTrackingHandler` to support custom user action tracking.
   This handler allows developers to customize how user actions (clicks, touches, etc.) are tracked in RUM data.
   Developers can modify action names, add custom properties, or skip tracking for specific actions.
2. Added `FTRUMConfig.setViewActivityTrackingHandler` to support custom Activity view tracking.
   This handler allows developers to customize how Activity views are tracked in RUM data.
   Developers can modify view names, add custom properties, or skip tracking for specific Activities.
3. Added `FTRUMConfig.setViewFragmentTrackingHandler` to support custom Fragment view tracking.
   This handler allows developers to customize how Fragment views are tracked in RUM data.
   Developers can modify view names, add custom properties, or skip tracking for specific Fragments.
4. Fixed the issue where `FTRUMGlobalManager.addAction` was missing bindUserData binding related
   information, such as userid.
5. Added `load_time` data metrics for Fragment views.
6. Added `FTRUMGlobalManager.updateTime` for customizing the current view's loading time.
7. Improve compatibility with OkHttp 3.12.x versions.
8. The tags added by appendRUMGlobalContext can be updated during the session.

---
# agent 1.6.13-beta02
1. The tags added by appendRUMGlobalContext can be updated during the session.

---
# agent 1.6.13-beta01
1. Same as agent 1.6.13-alpha01.

---
# agent 1.6.13-alpha01
1. Added `FTRUMConfig.setActionTrackingHandler` to support custom user action tracking.
   This handler allows developers to customize how user actions (clicks, touches, etc.) are tracked in RUM data.
   Developers can modify action names, add custom properties, or skip tracking for specific actions.
2. Added `FTRUMConfig.setViewActivityTrackingHandler` to support custom Activity view tracking.
   This handler allows developers to customize how Activity views are tracked in RUM data.
   Developers can modify view names, add custom properties, or skip tracking for specific Activities.
3. Added `FTRUMConfig.setViewFragmentTrackingHandler` to support custom Fragment view tracking.
   This handler allows developers to customize how Fragment views are tracked in RUM data.
   Developers can modify view names, add custom properties, or skip tracking for specific Fragments.
4. Fixed the issue where `FTRUMGlobalManager.addAction` was missing bindUserData binding related
   information, such as userid.
5. Added `load_time` data metrics for Fragment views.
6. Added `FTRUMGlobalManager.updateTime` for customizing the current view's loading time.
7. Improve compatibility with OkHttp 3.12.x versions.

---
# agent 1.6.12
1. Added `FTRUMConfig.setEnableTraceWebView` to configure whether to enable WebView data collection via Android SDK. 
   Use `FTRUMConfig.setAllowWebViewHost` to filter host addresses.
2. Added `ContentHandlerHelperEx.onExceptionWithFilter` to filter local network errors.
3. Added `FTSDKConfig.setRemoteConfiguration` to support enabling remote conditional configuration.
   Added `FTSDKConfig.setRemoteConfigMiniUpdateInterval` to set the minimum update interval 
   after enabling remote control.

---
# agent 1.6.12-beta01
1. Fixed the issue of empty webHost configuration causing exceptions.

---
# agent 1.6.12-alpha02
1. Added `FTSDKConfig.setRemoteConfiguration` to support enabling remote conditional configuration. 
   Added `FTSDKConfig.setRemoteConfigMiniUpdateInterval` to set the minimum update interval after enabling remote control.

---
# agent 1.6.12-alpha01
1. Added `FTRUMConfig.setEnableTraceWebView` to configure whether to enable WebView data collection via Android SDK. 
   Use `FTRUMConfig.setAllowWebViewHost` to filter host addresses.
2. Added `ContentHandlerHelperEx.onExceptionWithFilter` to filter local network errors.

---
# agent 1.6.11
1. Added `FTRUMConfig.setEnableTraceUserViewInFragment` to support fragment view data collection, default is false.
2. Added `FTSDKConfig.setLineDataModifier` and `FTSDKConfig.setDataModifier` to support data write replacement 
   and data desensitization.
3. Added `FTRUMConfig.setSessionErrorSampleRate` to support error sampling. 
   When not sampled by `setSamplingRate`, errors can sample RUM data from the previous minute.
4. When `FTSDKConfig.setEnableAccessAndroidID(false)` is set, a local random `uuid` is used as `device_uuid`.
5. Optimized high-frequency log writing, data synchronization, and idle data closing logic.

---

# agent 1.6.11-beta02
1. Fixed the issue where data sampled by `FTRUMConfig.setSessionErrorSampleRate` was not reported.
2. Fixed the issue where, after hitting the `FTRUMConfig.setSessionErrorSampleRate` sample, 
   the page with errors had `view_error_count` as 0.

---
# agent 1.6.11-beta01
1. Same as agent 1.6.11-alpha03.

---
# agent 1.6.11-alpha03
1. Optimized data synchronization logic.
2. Optimized database idle close logic.
3. When FTSDKConfig.setEnableAccessAndroidID(false) is set, a local random uuid is used as device_uuid.

---
# agent 1.6.11-alpha02
1. Added `FTRUMConfig.setSessionErrorSampleRate` to support error sampling. When an error occurs, 
   RUM data from the previous minute can be sampled and collected.

---
# agent 1.6.11-alpha01
1. Optimized high-frequency log writing performance.
2. Added `FTRUMConfig.setEnableTraceUserViewInFragment` to support fragment view data collection, default is false.
3. Added `FTSDKConfig.setLineDataModifier` and `FTSDKConfig.setDataModifier` to support data write replacement, 
   suitable for data desensitization.

---
# agent 1.6.10
1. Supported adding a unique ResourceID to okhttp requests to solve the problem of trace_id 
   and span_id misalignment in high-concurrency identical requests. ft-plugin 1.3.5 
   and above support automatic ResourceID addition.
2. Fixed the issue of circular calls with other crash collection SDKs when initializing RUM configuration multiple times.
3. When jumping from a native page to a WebView page, the native page name is used to fill in view_referrer.
4. Fixed the issue where network request IOException rethrows altered the original type.
5. FTSDKConfig added `setProxy`, `setProxyAuthenticator`, and `setDns` for configuring Proxy, 
   ProxyAuthenticator, and Dns for OkHttp data sync requests.
6. OkHttp data sync requests support round-robin connection for known hostName DNS IPs.

---
# agent 1.6.10-beta01
1. Same as agent 1.6.10-alpha03.

---
# agent 1.6.10-alpha03
1. Supported adding a unique ResourceID to okhttp requests to solve the problem of trace_id 
  and span_id misalignment in high-concurrency identical requests. ft-plugin 1.3.5 
  and above support automatic ResourceID addition.
2. Fixed the issue of circular calls with other crash collection SDKs when initializing RUM configuration multiple times.
3. When jumping from a native page to a WebView page, the native page is used to fill in view_referrer in WebView data.
4. Underlying network request library supports multiform.

---
# agent 1.6.10-alpha02
1. FTSDKConfig added Proxy, ProxyAuthenticator, and Dns configuration for data sync OkHttp requests.
2. OkHttp data sync supports round-robin optimization for known hostName DNS IPs.

---
# agent 1.6.10-alpha01
1. Network request IOException rethrow altered the original type issue.

---
# agent 1.6.9
1. Modified the isAppForeground judgment mechanism to adapt to privacy-sensitive information detection.
2. Added new `resource` data fields: `resource_first_byte_time`, `resource_dns_time`, `resource_download_time`,
  `resource_connect_time`, `resource_ssl_time`, supporting enhanced display of Resource timing in Guanceyun 
   and alignment with the APM flame graph timeline.
3. Optimized sync retry mechanism, removed the option to directly discard data with `FTSDKConfig.setDataSyncRetryCount(0)`.
4. FTSDKConfig.enableDataIntegerCompatible is enabled by default to be compatible with web numeric floating-point data.
5. Fixed the issue of duplicate crash data when initializing RUM configuration multiple times.

---

# agent 1.6.9-beta04
1. isAppInForeground adapted to privacy detection rules.
2. Fixed the issue of duplicate crash data when initializing RUM configuration multiple times.

---
# agent 1.6.9-beta03
1. Added X-Pkg-Id data tracking header.
2. FTSDKConfig.enableDataIntegerCompatible is enabled by default.

---
# agent 1.6.9-beta02
1. Data synchronization logic optimization.
2. Cold and hot start logic optimization.

---
# agent 1.6.9-beta01
1. Adjusted the calling rules of Utils.isAppForeground() before SDK initialization.
2. Added resource data fields: resource_first_byte_time, resource_dns_time, resource_download_time, 
   resource_connect_time, resource_ssl_time for optimized display in Guanceyun 
   and support for APM flame graph time alignment.

---
# agent 1.6.9-alpha01
1. Optimized sync retry mechanism, removed the option to directly discard data 
   with `FTSDKConfig.setDataSyncRetryCount(0)`.

---
# agent 1.6.8
1. Fixed inaccurate fps collection when initializing RUM configuration multiple times.
2. Fault tolerance for upgrading old version cached data.
3. FTRUMConfig.setOkHttpTraceHeaderHandler migrated to FTTraceConfig.setOkHttpTraceHeaderHandler.
4. Enhanced internal information and performance optimization for WebView SDK.

---
# agent 1.6.8-beta01
1. FTRUMConfig.setOkHttpTraceHeaderHandler migrated to FTTraceConfig.setOkHttpTraceHeaderHandler.

---
# agent 1.6.8-alpha02
1. Enhanced internal information and performance optimization for webview SDK.
2. Optimized SDK version information transmission.

---
# agent 1.6.8-alpha01
1. Fixed inaccurate fps collection when initializing RUM configuration multiple times.
2. Fault tolerance for upgrading old version data.

---
# agent 1.6.7
1. Supported custom FTTraceInterceptor.HeaderHandler and associating with RUM data.
2. Supported changing the content written by ASM for FTTraceInterceptor.HeaderHandler 
   via FTRUMConfig.setOkHttpTraceHeaderHandler, and for FTResourceInterceptor.ContentHandlerHelper 
   via FTRUMConfig.setOkHttpResourceContentHandler.
3. Optimized crash collection capability, adapted to scenarios where system.exit is triggered by some OS, 
   causing crash data to not be collected.
4. Fixed the issue where tag occasionally becomes an empty string, causing data to not be reported properly.
5. Optimized ASM OkHttpListener EventListener override logic, supports retaining original project
   EventListener event parameter passing.

---
# agent 1.6.7-beta02
1. Same as 1.6.7-alpha05.

---
# agent 1.6.7-alpha05
1. Optimized ASM OkHttpListener EventListener override logic, supports retaining original EventListener event parameter passing.

---
# agent 1.6.7-alpha04
1. Supported global setting of custom FTTraceInterceptor.HeaderHandler 
   and FTResourceInterceptor.ContentHandlerHelper methods.
2. Fixed the issue where tag occasionally becomes an empty string, causing data reporting failure.

---
# agent 1.6.7-alpha02
1. Optimized crash collection capability, adapted to scenarios where system.exit is triggered by some OS, 
  causing crash data to not be collected.
2. Fixed the issue where data sync fails when the network becomes available again.

---
# agent 1.6.7-beta01
1. Fixed wrong long task error configuration logic.

---
# agent 1.6.7-alpha01
1. Supported changing the corresponding traceId and spanId in the link.

---
# agent 1.6.6
1. Optimized network status and type acquisition, supported ethernet network type display.
2. Optimized the issue of frequent database closing during data writing in no-network state.
3. Fixed the issue where the number of data entries deviated from the set number when discarding logs and RUM discarding old data.
4. TV device button event adaptation, removed non-TV device tags.
5. Supported limiting RUM data entry count via `FTRUMConfig.setRumCacheLimitCount(int)`, default 100_000.
6. Supported limiting total cache size via `FTSDKConfig enableLimitWithDbSize(long dbSize)`. 
   After enabling, `FTLoggerConfig.setLogCacheLimitCount(int)` and `FTRUMConfig.setRumCacheLimitCount(int)` will be invalid.
7. Optimized Session refresh rules when device has no operation.

---
# agent 1.6.6-beta02
1. Adjusted SDK log output behavior.
2. Optimized log rules when discarding old data in certain scenarios.

---
# agent 1.6.6-beta01
1. Optimized db cache limit SDK log output.

---
# agent 1.6.6-alpha01
1. Inherited ft-sdk:1.6.5-alpha01, merged 1.6.5 updates.

---
# agent 1.6.5
1. Weakened WebView parameter null prompts during AOP process.
2. Optimized long Session update mechanism when app is in background.

---
# agent 1.6.5-beta04
1. Weakened WebView parameter null prompts during AOP process.
2. Optimized long Session update mechanism when app is in background.
3. Inherited ft-sdk:1.6.4.

---

# agent 1.6.5-alpha01
1. Optimized network status and type acquisition, supported ethernet network type display.
2. Optimized the issue of frequent database closing during data writing in no-network state.
3. Fixed the issue where data deviation occurred when discarding logs and RUM discarding old data.
4. TV device button event adaptation and non-TV device tag removal.
5. Supported limiting total cache size via `FTSDKConfig enableLimitWithDbSize(long dbSize)`.
   After enabling, `FTLoggerConfig#setLogCacheLimitCount(int)` and `FTRUMConfig#setRumCacheLimitCount(int)` 
   will be invalid.

---
# agent 1.6.5-beta03
1. Modified default `FTRUMConfig.setRumCacheLimitCount(int)` parameter value to 100_000.

---
# agent 1.6.5-beta02
1. Modified default `FTRUMConfig.setRumCacheLimitCount(int)` parameter value to 200_000.

---
# agent 1.6.5-beta01
1. Added RUM entry count limit feature, supported limiting SDK maximum cache entry data 
   via `FTRUMConfig.setRumCacheLimitCount(int)`. Supported specifying discard new data or old data
   via `FTRUMConfig.setRumCacheDiscardStrategy(strategy)`.
2. Added SDK internal log level filtering feature.

---
# agent 1.6.4
1. Optimized App startup time statistics on API 24 and above.
2. Supported setting detection time range via `FTRUMConfig.setEnableTrackAppUIBlock(true, blockDurationMs)`.

---
# agent 1.6.4-beta01
1. Same as 1.6.4-alpha02

---
# agent 1.6.4-alpha02
1. Optimized frequent printing of permission-related error logs.
2. Added method to set longtask detection time range.

---
# agent 1.6.4-alpha01
1. Optimized App startup time statistics in high-version systems.
2. Optimized dynamic property binding mechanism on pages.

---
# agent 1.6.3
1. Optimized performance of custom addAction during high-frequency calls.
2. Supported using FTSDKConfig.setCompressIntakeRequests to configure deflate compression for sync data.

---
# agent 1.6.3-beta03
1. Optimized deletion logic for closed and synced actions.
2. Supported deflate compression for sync data.

---
# agent 1.6.3-beta02
1. Fixed the issue of data loss during high-frequency addAction calls.

---
# agent 1.6.3-beta01
1. Optimized addAction data reporting mechanism.

---
# agent 1.6.2
1. RUM added addAction method, supported property extension attributes and frequent continuous data reporting.

---
# agent 1.6.2-beta01
1. Same as 1.6.2-alpha01

---
# agent 1.6.2-alpha01
1. RUM added addAction method, supported property extension attributes and frequent continuous data reporting.

---
# agent 1.6.1
1. Fixed the issue where custom startView called separately in RUM caused FTMetricsMTR monitoring 
  thread not being recycled.
2. Supported adding dynamic properties via FTSdk.appendGlobalContext(globalContext),
  FTSdk.appendRUMGlobalContext(globalContext), FTSdk.appendLogGlobalContext(globalContext).
3. Supported clearing unreported cached data via FTSdk.clearAllData().
4. SDK setSyncSleepTime maximum limit extended to 5000 ms.

---
# agent 1.6.1-beta02
1. Fixed missing Log link RUM dynamic tag issue.

---
# agent 1.6.1-beta01
1. Modified dynamic tag override logic.
2. Simplified metrics monitoring logic.
3. Added cache data clearing logic.

---
# agent 1.6.1-alpha04
1. Fixed the issue where custom startView called separately in RUM caused FTMetricsMTR monitoring 
  thread not being recycled.

---
# agent 1.6.1-alpha03
1. Optimized timing of dynamic tags assignment.
2. Added global, log, RUM globalContext property dynamic setting methods.

---
# agent 1.6.0
1. Optimized data storage and sync performance.(Upgrading from old versions to 1.6.0 requires 
 configuring FTSDKConfig.setNeedTransformOldCache for old data compatibility sync)
2. Fixed the issue where calling Log.w(String,Throwable) caused exceptions when using ft-plugin.

---
# agent 1.6.0-beta01
1. Same as 1.6.0-alpha02
2. Optimized Inner Log cache cleanup rules.
3. Optimized line protocol conversion storage rules.

---
# agent 1.6.0-alpha02
1. Fixed log discard strategy.
2. Optimized global json data storage.

---
# agent 1.6.0-alpha01
1. Optimized data serialization storage rules.
2. Restored database persistence.
3. Merged 1.5.2 features.

---
# agent 1.5.3-alpha01
1. Fixed the issue where calling Log.w(String,Throwable) caused exceptions when using ft-plugin.

---
# agent 1.5.2
1. Added local network error type prompts for Error network_error to supplement Resource data with 
   resource_status=0 scenarios.
2. Fixed uncaughtException rethrow passing issue when setEnableTrackAppCrash(false).

---
# agent 1.5.2-beta03
1. Same as agent 1.5.2-alpha03

---
# agent 1.5.2-alpha03
1. Fixed uncaughtException rethrow passing issue when setEnableTrackAppCrash(false).

---
# agent 1.5.2-beta02
1. Added simple description for resource local network errors.

---
# agent 1.5.2-beta01
1. Same as agent 1.5.2-alpha02

---
# agent 1.5.2-alpha02
1. Added local network error type prompts for resource.

---
# agent 1.5.1
1. Added other thread code stack traces for Java Crash and ANR.
2. Added additional logcat configuration for Java Crash, Native Crash, and ANR.
3. Fixed the issue of frequent session_id updates in long session scenarios with no action updates.

---
# agent 1.5.1-beta02
1. Added logcat Native Crash and ANR configuration.
2. Optimized logcat output format.

---
# agent 1.5.1-beta01
1. Same as agent 1.5.1-alpha03

---
# agent 1.5.1-alpha03
1. Added other thread code stack traces for ANR and Java Crash.
2. Added additional logcat for Java Crash.
3. Fixed occasional session_id refresh exception issues.

---
# agent 1.5.1-alpha02
1. Optimized session_id refresh mechanism in long-time scenarios.

---
# agent 1.5.1-alpha01
1. Fixed the issue of frequent session_id updates in long session scenarios with no action updates.

---
# agent 1.5.0
1. Added remote ip address resolution for RUM resource network requests.
2. Fixed array thread safety issues caused by high-concurrency network requests after enabling RUM SampleRate.
3. Optimized ConnectivityManager.registerDefaultNetworkCallback method fault tolerance.
4. Added line protocol Integer data compatibility mode to handle web data type conflicts.
5. Optimized automatic collection of control resource name id in Action click.
6. Optimized SDK config configuration reading exception fault tolerance.

---
# agent 1.5.0-beta01
1. Same as agent 1.5.0-alpha04

---
# agent 1.5.0-alpha04
1. RUM Log Trace config reading critical scenario fault tolerance.

---
# agent 1.5.0-alpha03
1. Added remote ip address resolution for RUM resource network requests.
2. Added line protocol Integer data compatibility mode to handle web data type conflicts.

---
# agent 1.4.7-alpha01
1. Fixed array thread safety issues caused by high-concurrency network requests after enabling RUM SampleRate.
2. Optimized ConnectivityManager.registerDefaultNetworkCallback method fault tolerance.
3. Optimized automatic collection of control resource name id in Action click.

---
# agent 1.4.6
1. Optimized SDK initialization fault tolerance.
2. Added Status.Debug type for new logs.
3. Adjusted console log level correspondence: Log.i -> info, Log.d -> debug.
4. FTLogger custom logs support custom status field.

---
# agent 1.4.6-beta01
1. Same as agent 1.4.6-alpha02

---
# agent 1.4.6-alpha02
1. Added Status.Debug type for new logs.
2. FTLogger custom logs support custom status field.

---
# agent 1.4.6-alpha01
1. Optimized SDK initialization fault tolerance.

---
# agent 1.4.5
1. Optimized duplicate initialization compatibility.
2. Optimized c/c++ crash collection data sync logic to avoid deadlocks caused by unexpected 
   interruption and exit in certain scenarios.
3. Optimized startAction Property attribute writing logic to avoid thread safety access issues.

---
# agent 1.4.5-beta01
1. Optimized duplicate initialization compatibility.
2. Optimized c/c++ crash collection data sync logic to avoid deadlocks caused by unexpected interruption 
   and exit in certain scenarios.
3. Optimized startAction Property attribute writing logic to avoid thread safety access issues.

---
# agent 1.4.4
1. Database connection fault tolerance protection.
2. Fixed the issue where child process configuration was ineffective when setOnlySupportMainProcess was true.
3. Fixed the issue where Crash would not rethrow when RUM View collection was not enabled.

---
# agent 1.4.4-beta01
1. Fixed the issue where Crash would not rethrow when RUM View collection was not enabled.

---
# agent 1.4.4-alpha02
1. Fixed the issue where child process configuration was ineffective when setOnlySupportMainProcess was true.

---
# agent 1.4.4-alpha01
1. Database connection fault tolerance protection.

---
# agent 1.4.3
1. Supported Dataway and Datakit address upload.
2. Supported sending RUM data of Action, View, Resource, LongTask, Error types.
   * View, Action page jumps, control clicks are automatically collected, requires ft-plugin
   * Resource, automatically collected, only supports Okhttp, and requires ft-plugin
   * Native Crash and ANR in Error require ft-native
3. Supported sending Log data, console automatic writing, requires ft-plugin.
4. Link http header propagation, only supports Okhttp, and requires ft-plugin.
5. Supported data sync parameter configuration, request entry data, sync interval time, and log cache entry count.
6. Supported converting SDK internal logs to files.

---
# agent 1.4.3-beta04
1. Optimized high-speed cache strategy judgment conditions.

---
# agent 1.4.3-beta03
1. Optimized Action, View data generation methods.
2. Optimized SDK initialization.

---
# agent 1.4.3-beta02
1. Try to stopView when crash to supplement page stay time.
2. Extended data sync request timeout and response time.
3. Optimized internal log output.
4. Fixed log discard old data strategy table name error issue.

---
# agent 1.4.3-beta01
1. Internal log file writing method try-with-resources protection.
2. agent 1.4.3-alpha01, agent 1.4.3-alpha02, agent 1.4.3-alpha03.

---
# agent 1.4.3-alpha03
1. Transmission performance optimization.
2. Added javadoc and source jar to aar.
3. Optimized internal file log management.

---
# agent 1.4.3-alpha02
1. Fixed Native Library version number acquisition method.

---
# agent 1.4.3-alpha01
1. Optimized Native Crash capture timing, will try to capture at crash moment.
2. Java Crash rethrows after crash is stored.

---
# agent 1.4.2-alpha04
1. Added sync request interval time setting.

---
# agent 1.4.2-alpha03
1. Added internal log to file method.

---
# agent 1.4.2-alpha02
1. Added log maximum cache entry count limit.

---
# agent 1.4.2-alpha01
1. Added automatic sync switch, supported manual data upload.
2. Added arch cpu abi architecture field display.
3. Supported modifying sync request single request data.

---
# agent 1.4.1-beta01
1. agent 1.4.1-alpha01, agent 1.4.1-alpha02, agent 1.4.1-alpha03.
2. Adjusted longtask occurrence time point.

---
# agent 1.4.1-alpha03
1. Adapted webview time precision issues.
2. Adjusted skywalking propagation header service parameters.

---
# agent 1.4.1-alpha02
1. Added ANR Error events and logs for crashes caused by ANR.
2. Fixed the issue where resource was not sent when using encryption algorithms in Okhttp,
   relying solely on ASM writing.
3. Supported custom Resource content, enabled together with FTTraceConfig.enableAutoTrace 
   and FTRUMConfig.enableTraceUserResource.

---
# agent 1.4.1-alpha01
1. Fixed the issue of duplicate view display data caused by ultra-long sessions.
2. Fixed the issue of duplicate view data transmission caused by unfinished resources.
3. Modified random uuid algorithm without userid binding.
4. Added view_update_time increment to solve data concurrent write order issues.
5. Optimized data synchronization.

---
# agent 1.4.0-beta01
1. Optimized data synchronization mechanism.
2. Optimized internal log output.
3. Supported public network Dataway upload.
4. Supported custom error_type field attributes in error data.

---
# agent 1.3.17-alpha05
1. Optimized log output.
2. Added Resource null pointer data processing.

---
# agent 1.3.17-alpha04
1. Optimized retry mechanism.
2. Added addResource header map support.

---
# agent 1.3.17-alpha03
1. Added maximum sync count for data synchronization.
2. Added internal log takeover object.

---
# agent 1.3.17-beta01
1. Same as agent 1.3.17-alpha01, agent 1.3.17-alpha02.
2. Added custom TraceHeader.

---
# agent 1.3.17-alpha02
1. Supported custom data methods for resource.

---
# agent 1.3.17-alpha01
1. Optimized resource body size calculation logic.

---
# agent 1.3.16-beta03
1. Adjusted Open API structure.
2. Added Resource local error logic.

---
# agent 1.3.16-beta02
1. Optimized SDK shutdown.
2. Same as agent 1.3.16-alpha05.

---
# agent 1.3.16-alpha05
1. Weakened READ_PHONE_STATE permission dependency, optimized READ_PHONE_STATE error prompts.

---
# agent 1.3.16-alpha04
1. SDK lazy loading exception handling.

---
# agent 1.3.16-beta01
1. Weakened service process SDK initialization error prompts.

---
# agent 1.3.16-alpha02
1. Modified rules when tag and field are empty.

---
# agent 1.3.16-alpha01
1. Optimized AOP MenuItem click ActionName description generation.

---
# agent 1.3.15-beta01
1. Same as 1.3.15-alpha03.

---
# agent 1.3.15-alpha03
1. Modified webview js call service assignment.

---
# agent 1.3.15-alpha02
1. Modified webview js callback upload logic.

---
# agent 1.3.15-alpha01
1. Adapted to Alibaba Cloud Sophix hot fix integration causing inability to collect View data.

---
# agent 1.3.14-beta01
1. Same as 1.3.13-alpha01.
2. Added custom log printing to console feature.

---
# agent 1.3.13-alpha01
1. Added custom env.

---
# agent 1.3.12-beta01
1. Fixed the issue where okhttp dependency resource was not sent in certain cases in 3.12.0.

---
# agent 1.3.12-alpha01
1. Optimized TraceHeader logic.

---
# agent 1.3.11-beta02
1. Fixed incorrect Fetch/XHR count statistics in viewer.

---
# agent 1.3.11-beta01
1. Same as agent 1.3.11-alpha01, agent 1.3.11-alpha02.

---
# agent 1.3.11-alpha02
1. Fixed compiler method index error but normal compilation issue.

---
# agent 1.3.11-alpha01
1. Optimized test log output.
2. Added AOP Ignore method.
3. Fixed Resource data loss issue.

---
# agent 1.3.10-beta01
1. Adjusted log Tag.

---
# agent 1.3.10-alpha01
1. Adapted to AGP 3.2.0 and below, removed lambda syntax.

---
# agent 1.3.9-beta02
1. Optimized DeviceMetricsMonitorType, ErrorMonitorType Config parameter passing.

---
# agent 1.3.9-beta01
1. Optimized test case adaptation.
2. Added documentation comments.

---
# agent 1.3.9-alpha02
1. Optimized dependency on com.google.android.material:material.

---
# agent 1.3.9-alpha01
1. Added extension parameters for View, Action, Resource, Error, LongTask, Log.

---
# agent 1.3.8-beta03
1. Modified DDtrace Header Propagation rules.

---
# agent 1.3.8-beta02
1. Fixed cold start time error in cross-platform SDK applications.

---
# agent 1.3.8-beta01
1. Same as agent 1.3.8-alpha05.

---
# agent 1.3.8-alpha05
1. Optimized startup time statistics.
2. Android ID acquisition logic.

---
# agent 1.3.8-alpha04
1. Changed MonitorType variable to Enum type.

---
# agent 1.3.8-alpha03
1. Adjusted user ext setting type.

---
# agent 1.3.8-alpha02
1. Fixed incorrect Guanceyun js and webview callback issues.

---
# agent 1.3.8-alpha01
1. Expanded user data binding fields.
2. Released FTAutoTrack WebView settings.

---
# agent 1.3.7-beta01
1. Same as agent 1.3.7-alpha04.

---
# agent 1.3.7-alpha04
1. Merged agent 1.3.6-beta05, agent 1.3.6-beta06 features.
2. Fixed battery maximum value error.

---
# agent 1.3.7-alpha03
1. Modified CPU metrics rules.

---
# agent 1.3.7-alpha02
1. Fixed cold start statistics time rules.

---
# agent 1.3.7-alpha01
1. Added battery, memory, CPU, FPS monitoring data support.

---
# agent 1.3.6-beta06
1. Modified session time statistics rules.

---
# agent 1.3.6-beta05
1. Optimized cold start rules.

---
# agent 1.3.6-beta04
1. Optimized action statistics.

---
# agent 1.3.6-beta03
1. Optimized cold start time statistics.

---
# agent 1.3.6-beta02
1. Added resource null value supplement logic.

---
# agent 1.3.6-bete01
1. agent 1.3.6-alpha01, 1.3.6-alpha02 update content.

---
# agent 1.3.6-alpha02
1. Optimized action time statistics.

---
# agent 1.3.6-alpha01
1. Fixed application code start statistics.
2. Fixed tcp, dns metrics exceptions.
3. Optimized long task statistics.

---
# agent 1.3.5-beta02
1. Fixed view rum config configuration issue.

---
# agent 1.3.5-beta01
1. Same as agent 1.3.5-alpha01.

---
# agent 1.3.5-alpha01
1. Fixed OkHttp 3.12 compatibility crash issue.

---
# agent 1.3.4-beta01
1. Removed redundant code.
2. Improved test case coverage.

---
# agent 1.3.4-alpha04
1. Removed config action association with app login.

---
# agent 1.3.4-alpha03
1. Branch merge updates.

---
# agent 1.3.4-alpha02
1. Fixed the issue where closed actions were still modified in duration.

---
# agent 1.3.4-alpha01
1. Modified startup event calculation rules.
2. Modified RUM page viewReferrer recording rules.

---
# agent 1.3.3-alpha05
1. Fixed ID overflow issue.

---
# agent 1.3.3-alpha04
1. Fixed DDTrace ID algorithm.

---
# agent 1.3.3-alpha02
1. Removed redundant Trace configuration.

---
# agent 1.3.3-alpha01
1. Supported Skywalking, W3c TraceParent.
2. Added single header support for Zipkin.

---
# agent 1.3.2-alpha02
1. Fixed Trace and log tags underlying mutual pollution issue.

---
# agent 1.3.2-alpha01
1. Added Trace Log and global globalContext features.

---
# agent 1.3.1-alpha15
1. Fixed the issue where ResponseBody could not be read when trace returned 400+ errors.

---
# agent 1.3.1-alpha14
1. Fixed the issue where single Trace data did not trigger synchronization.

---
# agent 1.3.1-alpha13
1. Optimized Trace resource scheduling logic, removed sequential call requirements.

---
# agent 1.3.1-alpha12
1. Optimized resource, trace automatic data capture logic judgment.

---
# agent 1.3.1-alpha11
1. Optimized thread pool nesting issues.

---
# agent 1.3.1-alpha10
1. Fixed thread pool deadlock issue.

---
# agent 1.3.1-alpha09
1. Fixed thread pool core count.

---
# agent 1.3.1-alpha08
1. Added crash protection for uninitialized situations.

---
# agent 1.3.1-alpha07
1. Handled occasional crash issues.

---
# agent 1.3.1-alpha06
1. Changed trace automatic configuration settings.

---
# agent 1.3.1-alpha05
1. Adjusted method visibility modifiers.
2. Added method comments.

---
# agent 1.3.1-alpha04
1. Optimized AddError.

---
# agent 1.3.1-alpha03
1. Adjusted user behavior tracking logic.
2. RUM opened LongTask interface.

---
# agent 1.3.1-alpha02
1. Restored url path encode display method.

---
# agent 1.3.1-alpha01
1. Opened RUM, TRACE interfaces.
2. Added third-party library judgment.

---
# agent 1.2.4-alpha02
1. Added escape rules to line protocol.

---
# agent 1.2.4-alpha01
1. Adjusted RUM resource statistics algorithm.

---
# agent 1.2.3-alpha03
1. Modified custom tag methods.

---
# agent 1.2.3-alpha02
1. Fixed SpanId and TraceId error logic in Trace feature.

---
# agent 1.2.3-alpha01
1. Added RUM custom tag feature.

---
# agent 1.2.2-alpha01
1. Added log level filtering feature.
2. Added console log prefix filtering feature.
3. Removed redundant permission declarations.

---
# agent 1.2.1-alpha01
1. Added log level filtering feature.
2. Added console log prefix filtering feature.
3. Removed redundant permission declarations.

---
# agent 1.2.0-alpha06
1. Adapted to okhttp3 3.12.0 version.

---
# agent 1.2.0-alpha05
1. Fixed UIBlock error condition reading issue.
2. Optimized UIBlock algorithm.

---
# agent 1.2.0-alpha04
1. Fixed action viewName error issue.
2. Optimized Tab click description.

---
# agent 1.2.0-alpha03
1. Fixed action id judgment issue.
2. Fixed click event action_name error issue.

---
# agent 1.2.0-alpha02
1. Modified action_name description.
2. Fixed action time statistics error issue.

---
# agent 1.2.0-alpha01
1. Added log link association RUM feature.
2. Added DDtrace link type.
3. Replanned RUM Trace Log configuration.

---
# agent 1.1.0-alpha11
1. Supplemented missing resource fields.

---
# agent 1.1.0-alpha10
1. Fixed rapid page switching statistics error issue.
2. Fixed statistics misalignment issue.

---
# agent 1.1.0-alpha09
1. Fixed statistics deviation issue.

---
# agent 1.1.0-alpha08
1. Modified response size statistics.

---
# agent 1.1.0-alpha07
1. Optimized action duration statistics.

---
# agent 1.1.0-alpha06
1. Fixed long task calculation issue.
2. Removed launch action viewid attribute.

---
# agent 1.1.0-alpha04
1. Optimized resource count statistics.
2. Added duration action logic.

---
# agent 1.1.0-alpha03
1. Added trace resource attributes.
2. Added user action configuration.

---
# agent 1.1.0-alpha02
1. Optimized action statistics algorithm.
2. Modified long task time calculation.

---
# agent 1.1.0-alpha01
1. RUM added action, session, view statistics features.

---
# agent 1.0.4-alpha17
1. Supplemented missing fields.

---
# agent 1.0.4-alpha16
1. Performed field replacement.

---
# agent 1.0.4-alpha15
1. Fixed device model space translation error.

---
# agent 1.0.4-alpha14
1. Further optimized page time statistics algorithm.

---
# agent 1.0.4-alpha13
1. Fixed deadlock and lag issues caused by no network.
2. Optimized app startup time statistics.

---
# agent 1.0.4-alpha12
1. Optimized data assembly, reduced transmission data.

---
# agent 1.0.4-alpha09
1. Fixed Trace address and transmission data structure issues.

---
# agent 1.0.4-alpha06
1. Fixed exposed methods.

---
# agent 1.0.4-alpha04
1. Adjusted data structure, optimized performance.
2. Provided time precision.

---
# agent 1.0.4-alpha03
1. Reduced features.
2. Added RUM data output.

---
# agent 1.0.4-alpha02
1. Fixed Object output data issue.
2. Optimized test cases.

---
# agent 1.0.4-alpha01
1. Added network response time statistics.
2. Added crash, lag, ANR statistics.

---
# agent 1.0.3-beta01
1. Fixed several error issues, released stable version.

---
# agent 1.0.3-alpha12
1. App startup reports one object data.

---
# agent 1.0.3-alpha09
1. Fixed log format issue.

---
# agent 1.0.3-alpha01
1. Added trace feature.
2. Added service retry mechanism.
3. Added log reporting feature.
4. Added event Flow log feature.

---
# agent 1.0.2-alpha14
1. Added page alias and event alias.

---
# agent 1.0.2-alpha01
1. Independent monitoring module, provided periodic reporting feature.

---
# agent 1.0.1-alpha10
1. Reporting flow chart.
2. Modified monitoring item indicator set.

---
# agent 1.0.0
1. User custom tracking points.
2. FT Gateway data synchronization.
