# LoopCast Live

**LoopCast Live** is a native Android (Kotlin + Jetpack Compose) multi-platform infinite video loop and live RTMP/RTMPS streaming encoder targeting YouTube Live, Facebook Live, and custom RTMP/RTMPS endpoints.

## Architecture

- **UI Layer (`feature/*`, `ui/theme/*`)**: Material 3 dark broadcast studio theme with bundled Google Fonts (`Space Grotesk`, `Plus Jakarta Sans`, `JetBrains Mono`), adaptive `NavigationBar` / `NavigationRail`, and all 12 screens (`Home`, `Library`, `Playlists`, `PlayerPreview`, `Destinations`, `YouTubeConfig`, `FacebookConfig`, `CustomRtmpConfig`, `LiveDashboard`, `EncoderSettings`, `History`, `AppSettings`).
- **Media Engine (`mediaengine/*`)**:
  - **Preview**: AndroidX Media3 `ExoPlayer` (`REPEAT_MODE_ONE` / `REPEAT_MODE_ALL`).
  - **Shared Hardware Pipeline**: `MediaExtractor` + `MediaCodec` video/audio decoders -> OpenGL ES 2.0 `EglSurfaceRenderer` -> shared `MediaCodec` H.264/AVC (`COLOR_FormatSurface`, CBR, configurable GOP) and AAC-LC hardware encoders.
  - **Infinite Loop Synchronization**: `LoopTimestampCoordinator` keeps video and audio presentation timestamps strictly monotonic across infinite single-video and multi-video playlist transitions.
- **Streaming Engine (`streamingengine/*`)**:
  - **StreamRouter**: Central packet fan-out hub delivering `EncodedPacket` streams (with cached `AVCDecoderConfigurationRecord`, `AudioSpecificConfig`, and on-demand IDR keyframe requests) to independent `DestinationOutputWorker` instances.
  - **Native RTMP/RTMPS Transport (`RtmpClient` + `FlvTagMuxer`)**: Binary RTMP 1.0 handshake (C0/C1/C2), AMF0 command lifecycle (`connect`, `releaseStream`, `FCPublish`, `createStream`, `publish`), FLV AVC/AAC tag muxing, and TLS hostname verification for `rtmps://`.
  - **Platform Adapters**: `YouTubeLiveAdapter`, `FacebookLiveAdapter`, and `CustomRtmpAdapter` with platform-specific ingestion validation and live connection testing.
  - **Background Service**: `LoopCastForegroundService` (`foregroundServiceType="mediaPlayback|dataSync"`) with persistent notification, `WakeLock`, and notification "Stop All" action.
- **Data & Security (`core/*`, `data/*`)**:
  - **Room**: Video Library, Playlists, Ordered Playlist Entries, Destination Profiles, and per-destination Streaming History.
  - **DataStore**: Default encoding profile, loop mode, auto-reconnect, thermal protection, and battery threshold preferences.
  - **Android Keystore**: AES-256-GCM encryption (`AndroidKeystoreCredentialCipher`) for all stream keys; keys are never logged or exposed in error reports.

## Building & Testing

```bash
gradle :app:testDebugUnitTest
gradle :app:assembleDebug
```

The compiled debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.
