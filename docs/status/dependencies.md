# Dependency inventory

All versions are the latest stable on 2026-12-04, pinned in `gradle/libs.versions.toml`.

| Dependency | Version | Licence | Why |
|---|---|---|---|
| Android Gradle Plugin | 9.5.3 | Apache-2.0 | Build |
| Kotlin (incl. Compose and serialization plugins) | 2.5.0 | Apache-2.0 | Language |
| KSP | 2.3.15 | Apache-2.0 | Room code generation |
| Jetpack Compose BOM | 2026.12.00 | Apache-2.0 | UI |
| AndroidX core, activity, lifecycle, navigation | 1.19.1 / 1.13.0 / 2.11.1 / 2.10.2 | Apache-2.0 | Platform |
| Room | 2.8.5 | Apache-2.0 | Local database |
| WorkManager | 2.12.0 | Apache-2.0 | Background sync |
| DataStore | 1.3.0 | Apache-2.0 | Settings |
| OkHttp | 5.5.1 | Apache-2.0 | HTTPS |
| kotlinx.coroutines / serialization | 1.11.0 / 1.13.0 | Apache-2.0 | Concurrency, JSON |
| JUnit 4, Robolectric, androidx.test core, MockWebServer | 4.13.2 / 4.18.1 / 1.7.0 / 5.5.1 | EPL-1.0 / MIT / Apache-2.0 / Apache-2.0 | Tests only |
| Inter, DM Serif Display, JetBrains Mono | Google Fonts main, 2026-12-04 | SIL OFL 1.1 | Foundry typefaces |

Added 2026-12-08:
| Library | Version | Why | Notes |
|---|---|---|---|
| org.unifiedpush.android:connector | 3.3.6 | Notifications without Google push | Pulls Tink 1.24 (plain Java crypto, no Play Services) to decrypt WebPush |
| Heroicons (paths copied into `FoundryIcons.kt`) | 2.x | Icons. MIT | No library added |
| sherpa-onnx (GitHub release AAR) | 2.0.2 | On-phone speech. Apache-2.0 | Not on Maven; Gradle downloads it and checks a pinned SHA-256. arm64 only in release |

Speech models, downloaded by the person and never bundled in the APK (2026-12-23):
| Model | Licence | Source |
|---|---|---|
| Parakeet TDT 0.6b v2 (NVIDIA) | CC-BY-4.0 | sherpa-onnx's int8 export on Hugging Face |
| Silero VAD | MIT | sherpa-onnx releases |
| pyannote segmentation 3.0 | MIT | sherpa-onnx's export on Hugging Face |
| NeMo TitaNet small (NVIDIA) | CC-BY-4.0 | sherpa-onnx releases |
| Supertonic 2 (Supertone) | Model: OpenRAIL-M (carries use restrictions). Code: MIT | sherpa-onnx's int8 export on Hugging Face |

CC-BY-4.0 asks for attribution: this table is it. Work Manager testing and Compose UI testing (Apache-2.0) were added for tests only.

No Google Play Services, Firebase, analytics or crash-reporting SDKs (ADR-0002). Dev server: Node built-ins only.

To do: CycloneDX SBOM and dependency vulnerability scan in CI.
