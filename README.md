# 무음 카메라 (Silent Camera) — iOS · Android

최신 iPhone 기본 카메라 앱과 같은 사용 경험을 목표로 한 **무음 카메라**입니다.
사진·비디오·인물·파노라마·슬로모·타임랩스(iOS는 시네마틱 포함)를 지원하고, 어떤 모드에서도 셔터음과 녹화 시작·종료음이 나지 않습니다.

| 플랫폼 | 위치 | 기술 |
|---|---|---|
| iOS 27 (iPhone) | `SilentCamera/`, `Shared/`, `CaptureExtension/`, `Widgets/`, `SharedIntents/` | SwiftUI · AVFoundation · Core Image · Vision · Liquid Glass(`glassEffect`) |
| Android 10+ (API 29+) | `android/` | Kotlin · Jetpack Compose · CameraX 1.7 / Camera2 Interop · ML Kit · Backdrop + AGSL(Liquid Glass UI 렌즈 포팅) |

---

## 1. 조사 요약과 구현 계획

1. **기본 카메라 앱 기능 조사**: iOS 27 카메라 앱의 모드, 컨트롤, 설정 항목을 조사하고 공개 API(AVFoundation, AVKit, LockedCameraCapture)로 구현할 수 있는지 확인했습니다. 결과는 4장과 5장에 정리했습니다.
2. **Liquid Glass 조사**: HIG Materials, “Adopting Liquid Glass”, `glassEffect` / `GlassEffectContainer` / `glassEffectID` 문서를 바탕으로 iOS UI를 시스템 머티리얼로 구성했습니다. 그 결과 유리 질감과 빛 반응이 시스템과 같습니다.
3. **무음 전략 선정**: 지역마다 OS 규정이 다르므로, 소리를 *끄는* 방식이 막힌 곳에서는 소리가 *원천적으로 나지 않는* 파이프라인으로 바꿉니다. 자세한 내용은 2장에 있습니다.
4. **구현 순서**: 캡처 엔진 → 무음 사진 파이프라인 → 무음 비디오 → 인물/파노라마 → Liquid Glass UI → 잠금 화면 확장과 제어 센터 → Android 네이티브 앱 → CI 빌드와 스크린샷.

---

## 2. 무음 전략

### iOS

| 대상 | 방식 | 근거 |
|---|---|---|
| 사진 (셔터음 억제를 허용하는 지역) | **System 엔진**: `AVCapturePhotoOutput` + `isShutterSoundSuppressionEnabled = true`. Deep Fusion, Smart HDR, 24/48MP, ProRAW 등 시스템 사진 파이프라인을 그대로 씁니다. | `isShutterSoundSuppressionSupported`가 `true`일 때만 사용합니다. |
| 사진 (한국·일본 등 억제가 허용되지 않는 지역) | **Silent Frame 엔진**: `AVCapturePhotoOutput`을 아예 쓰지 않고, 최대 해상도 비디오 프레임으로 사진을 만듭니다. | 셔터를 누른 순간의 프레임을 써서 셔터 지연이 없습니다. 저조도에서는 Vision 정합과 다중 프레임 평균으로 노이즈를 줄이고, 야간 모드는 1–10초 장노출 프레임을 스택합니다. |
| Live Photo | 다운스케일한 HEVC 링 버퍼(약 3초)로 셔터 전후 1.5초 영상을 만들고, Photos가 사진과 짝지을 수 있는 메타데이터를 넣습니다. | `AVCapturePhotoOutput`의 Live Photo 기능을 쓰지 않으므로 소리가 나지 않습니다. |
| 비디오, 시네마틱, 슬로모, 타임랩스 | `AVCaptureVideoDataOutput` + `AVAssetWriter`로 직접 인코딩합니다. | `AVCaptureMovieFileOutput`이나 AVKit 녹화 UI가 내는 시작·종료음 경로를 거치지 않습니다. |
| 하드웨어 버튼 (음량 버튼, 카메라 컨트롤, AirPods) | `.onCameraCaptureEvent(defaultSoundDisabled: true)` | 시스템 기본 캡처 사운드를 끕니다. |

엔진은 자동으로 선택됩니다. **설정 › 무음 촬영**에서 현재 엔진을 확인하고 바꿀 수 있습니다.

### Android

| 대상 | 방식 |
|---|---|
| 사진 (기본: **Frame 엔진**) | `ImageAnalysis`로 받은 최고 해상도 YUV 프레임을 RGB로 변환하고, 다중 프레임을 정합해 노이즈를 줄입니다. 야간 모드는 3–8장을 스택하고 톤을 올립니다. 정지 화상 캡처 요청 자체를 보내지 않으므로, 펌웨어가 셔터음을 강제하는 기기에서도 소리가 나지 않습니다. |
| 사진 (**System 엔진**, 조건부) | CameraX `ImageCapture`(ZSL / 지연 최소화 / 화질 최대화)를 씁니다. CameraX는 셔터음을 재생하지 않습니다. 다만 일부 지역의 펌웨어는 캡처 요청에 소리를 강제할 수 있어서, 다음 조건을 모두 만족할 때만 사용합니다: SIM·네트워크·로케일 국가가 한국·일본이 아니고, API 33 이상에서 `MediaActionSound.mustPlayShutterSound()`가 `false`. |
| 비디오, 슬로모 | CameraX `Recorder`(MediaCodec)를 씁니다. 시작·종료음이 없습니다. 슬로모는 `HighSpeedVideoSessionConfig`(120/240fps)를 씁니다. |
| 타임랩스 | 분석 프레임을 직접 `MediaCodec` + `MediaMuxer`로 인코딩합니다. 간격은 0.5초에서 시작해 길어질수록 자동으로 늘어납니다. |
| Live Photo | **Motion Photo** 형식으로 저장합니다: JPEG + XMP(`GCamera:MotionPhoto`) + MP4. |

---

## 3. 구조

```
Shared/Core        CameraController(세션·장치·포맷), FrameHub(프레임 분배), DeviceCatalog, SimulatedCamera(시뮬레이터용 가상 카메라)
Shared/Capture     SystemPhotoEngine, SilentFrameEngine, LivePhotoRecorder, MovieRecorder, PanoramaEngine
Shared/Processing  FrameMerger(정합·병합), PhotoStyle(Core Image 스타일), PortraitRenderer(심도·조명), ImageEncoder(HEIF/JPEG/메타데이터)
SilentCamera/      앱(SwiftUI): CameraScreen, ModeSwitcher, ShutterButton, ZoomControl, TopBar, ControlsPanel, StylesPanel, SettingsView, MediaViewer, GlassKit
CaptureExtension/  잠금 화면 카메라 확장(LockedCameraCapture)
Widgets/           제어 센터·잠금 화면 컨트롤(ControlWidget)
SharedIntents/     CameraCaptureIntent

android/app/src/main/java/io/github/louis1618/nosoundcamera/
  camera/  CameraController(CameraX 바인딩·Camera2 Interop), FrameStillEngine, FrameMerger, SilentPolicy,
           MediaSaver(MediaStore·EXIF), MotionPhoto, TimeLapseEncoder, PanoramaStitcher, PortraitProcessor, PhotoStyles,
           ViewfinderReader(QR·바코드, 라이브 텍스트)
  ui/      CameraScreen, Chrome(상단 바·줌·모드 전환·셔터), Panels(컨트롤·스타일·프로), Overlays, RulerDial,
           Glass(머티리얼), GlassComponents(시트·알림·메뉴·툴바·토글·슬라이더 등 공통 컴포넌트), SettingsScreen, LiveTextUi
  gallery/ GalleryActivity, LibraryScreen(보관함·모음·앨범·검색), ViewerScreen(사진·비디오·Motion Photo 뷰어), MediaRepository
  editor/  EditorActivity, PhotoEditorScreen·PhotoRenderer·ColorPipeline(사진 편집), VideoEditorScreen·VideoPipeline(Media3 Transformer)
  scan/    DocumentDetector(검출·정밀화), DocumentProcessing(원근 보정·화질 보정), PdfWriter(OCR 텍스트 레이어 PDF), ScanSession, ScanScreens
  CameraViewModel, MainActivity(+SecureCameraActivity), CameraTileService
```

---

## 4. 기능 매트릭스

✅ 구현 · 🔁 대체 구현 · ❌ 미지원

| 기능 | iPhone 기본 카메라 | 이 앱 (iOS) | 이 앱 (Android) |
|---|---|---|---|
| 사진 | ✅ | ✅ (지역에 따라 System 또는 Silent Frame 엔진) | ✅ (Frame 엔진 또는 조건부 System 엔진) |
| 비디오 (4K/1080p/720p, 24·25·30·60fps, HDR) | ✅ | ✅ | ✅ (기기가 지원하는 품질·fps, HLG10 HDR) |
| 시네마틱 | ✅ | ✅ (AVFoundation 시네마틱 비디오 API, 지원 기기만) | ❌ |
| 인물 사진 + 조명 6종 + 심도(ƒ) 조절 | ✅ | ✅ (심도 맵 + Vision 인물 매트) | 🔁 (ML Kit 인물 분할 기반 배경 흐림) |
| 파노라마 (방향 전환, 가이드 화살표) | ✅ | ✅ | ✅ (해상도 제한) |
| 슬로모 (120/240fps) | ✅ | ✅ | ✅ (고속 세션을 지원하는 기기만) |
| 타임랩스 | ✅ | ✅ | ✅ |
| QuickTake (셔터 길게 누르기 → 녹화, 오른쪽 밀어 잠금) | ✅ | ✅ | ✅ |
| 연속 촬영 (셔터 왼쪽 밀기, 음량 높이기 버튼) | ✅ | ✅ | ✅ |
| 렌즈 전환 · 줌 (0.5×/1×/2×/…, 다이얼, 핀치) | ✅ | ✅ | ✅ (CameraX 논리 카메라 줌 범위) |
| 매크로 | ✅ | ✅ (자동 전환 + 매크로 컨트롤) | 🔁 (기기의 논리 카메라 자동 전환에 맡김) |
| 플래시 자동/켬/끔 | ✅ | ✅ (Silent Frame 엔진은 토치 / 전면은 화면 플래시) | ✅ (Frame 엔진은 토치 / 전면은 화면 플래시) |
| 야간 모드 (자동, 1–10초 조절) | ✅ | ✅ | 🔁 (다중 프레임 스택) |
| Live Photo | ✅ | ✅ | 🔁 (Motion Photo, 셔터 이전 구간 없음) |
| 타이머 3/5/10초 | ✅ | ✅ | ✅ |
| 비율 4:3 / 16:9 / 1:1 / 전체 화면 | ✅ | ✅ | ✅ |
| 노출 보정 다이얼, AE/AF 잠금(길게 누르기) | ✅ | ✅ | ✅ |
| 사진 스타일 (16종 + 톤/색상 패드 + 팔레트) | ✅ | 🔁 (Core Image 재현) | 🔁 (컬러 매트릭스 재현) |
| 격자, 수평계, 전면 미러링 | ✅ | ✅ | ✅ |
| 얼굴 인식 박스 | ✅ | ✅ | ✅ |
| 해상도 컨트롤 (24MP/48MP), ProRAW | ✅ | ✅ (System 엔진에서만) | ❌ |
| 액션 모드 / 향상된 흔들림 보정 | ✅ | ✅ | ✅ (안정화 모드) |
| 하드웨어 셔터 (음량 버튼, 카메라 컨트롤, AirPods) | ✅ | ✅ (카메라 컨트롤 슬라이더 포함) | ✅ (음량·카메라 키) |
| 잠금 화면 실행 / 제어 센터 | ✅ | ✅ (LockedCameraCapture 확장 + ControlWidget) | ✅ (보안 카메라 액티비티 + 빠른 설정 타일) |
| 렌즈 얼룩 알림 | ✅ | ✅ | ❌ |
| 프로 수동 조작 (ISO·셔터·WB·MF) | ❌ | — | ✅ (추가 기능) |
| QR·바코드 인식 (노란 실행 칩) | ✅ | — | ✅ (ML Kit, URL·Wi-Fi·전화·메일·지도·연락처·상품) |
| 라이브 텍스트 (뷰파인더 텍스트 선택·복사) | ✅ | — | ✅ (ML Kit 한국어·라틴 문자 인식) |
| 문서 스캔 | 🔁 (메모·파일 앱) | — | ✅ (카메라 SCAN 모드: 실시간 검출, 자동 촬영, 원근 보정, 그림자 제거, 4가지 필터, 검색 가능한 PDF) |
| 사진 앱 (보관함·모음·앨범·검색·뷰어·정보) | ✅ | 🔁 (사진 앱으로 연결) | ✅ (앱 안의 사진 앱) |
| 사진 편집 (조정 17종·필터 13종·자르기·회전·마크업·텍스트·모자이크) | ✅ | ❌ | ✅ |
| 비디오 편집 (트림·분할·복제·속도·볼륨·조정·필터·캔버스·텍스트) | 🔁 (사진 앱은 트림 위주) | ❌ | ✅ (Media3 Transformer로 내보내기) |
| Liquid Glass UI · 전환 애니메이션 · 햅틱 | ✅ | ✅ (시스템 `glassEffect`) | 🔁 (Liquid Glass UI의 WebGL2 렌즈를 AGSL로 포팅) |

---

## 5. 구현할 수 없거나 대체한 기능

### iOS (공개 API 한계)
- **시스템 셔터음 억제 (한국·일본 등)**: OS가 허용하지 않습니다. Silent Frame 엔진으로 대체했고, 다음과 같은 차이가 있습니다.
  - Deep Fusion, Smart HDR, Photonic Engine 같은 Apple의 정지 화상 전용 처리는 적용되지 않습니다. 대신 다중 프레임 노이즈 감소와 야간 스택을 씁니다.
  - 최대 해상도는 센서의 최고 비디오 포맷 해상도입니다. 기종에 따라 12MP 내외이고, 24/48MP와 ProRAW는 지원하지 않습니다.
- **Apple 사진 스타일 (언더톤·팔레트 렌더링)**: 서드파티에 공개되지 않아 Core Image로 재현했습니다. 미리보기와 저장본에 같은 결과가 적용됩니다.
- **Live Photo**: `AVCapturePhotoOutput`의 Live Photo를 쓰지 않고 직접 링 버퍼로 만들었습니다. 영상 해상도가 시스템보다 낮을 수 있습니다.
- **공간(Spatial) 사진·비디오, ProRes / Log 촬영, 오디오 믹스, 센터 스테이지 전면 카메라**: 이번 범위에서는 구현하지 않았습니다.
- **사진 앱 수준의 편집**: 앱 안의 뷰어는 보기·공유·삭제까지만 지원합니다. 편집은 사진 앱으로 넘깁니다.
- **인물 사진 촬영 후 심도·초점 재조정**: 시스템 사진 앱 전용 기능입니다.

### Android
- **시네마틱 모드**: 대응하는 공개 API가 없습니다.
- **Live Photo**: Motion Photo로 대체했습니다. 셔터 이전(pre-roll) 구간이 없고, 셔터 후 약 1.6초를 녹화합니다.
- **인물 사진 심도**: 심도 센서 대신 ML Kit 인물 분할 마스크로 배경을 흐립니다. 사람이 아닌 피사체는 분리되지 않습니다.
- **사진 스타일**: 컬러 매트릭스로 근사했습니다. 국소 톤 매핑은 없습니다.
- **녹화 중 사진**: 미리보기 해상도로 저장합니다.
- **파노라마**: 메모리 때문에 해상도를 제한합니다(프레임 폭의 최대 6배).
- **48MP / RAW**: Frame 엔진은 분석 스트림의 최대 해상도가 상한입니다. 대부분 12MP급입니다.
- **Liquid Glass**: 네이티브 머티리얼이 없어 [Liquid Glass UI](https://liquidglass.onemorethink.dev)(React·WebGL2, MIT)의 렌즈 셰이더(`engine.ts`)를 같은 상수 그대로 AGSL로 옮겨 Backdrop 라이브러리의 효과 체인에 얹었습니다(`ui/LiquidGlass.kt`). 120단위 설계 렌즈, 베벨 높이장에서 구한 법선으로 그리는 내부 음영과 림 라이트·프레넬·코스틱, 가장자리에서 더 휘고 더 흐려지는 굴절과 색 분산, 60% 틴트, 누르면 1.08배로 부풀며 눌린 곳으로 빛이 들어오는 GLOW와 LIGHT가 모두 원본 수치를 따릅니다. 시트·알림·메뉴는 원본 GlassDialog/GlassPopup처럼 10.25px 프로스트 뒤에 굴절합니다. 셰이더는 Android 13(API 33) 이상에서 동작하고, Android 12에서는 블러와 틴트만, Android 10–11에서는 불투명 틴트로 표시됩니다.
  - 이 라이브러리는 shadcn CLI로 설치하는 React 컴포넌트라서 Android에는 설치할 수 없습니다. 원본은 셰이더를 그대로 복사해 쓰라고 하지만 WebGL2/GLSL은 Android에서 돌지 않으므로, 수치와 식을 바꾸지 않고 AGSL로 옮겼습니다.
  - 옮기지 않은 것: 이웃 유리와 녹아 붙는 COHESION, 주변 페이지를 림에 비추는 MIRROR, 커서 조명, 포인터를 따라 늘어나는 PULL(모두 웹 페이지 전체를 읽어야 하는 기능), 표면 프로스트의 선명한 비율(0.89 대신 1로 그림).
  - **GlassActionButton**도 같은 방식으로 Compose에 옮겼습니다(`ui/GlassActionButton.kt`): 화살표가 떨어진 물방울로 떠 있다가, 누르면 몸체에 녹아들고(물방울 스프링 ω5/ω13), 진행 중에는 스피너, 성공하면 체크가 그려지며 유리가 한 번 부풉니다. 라벨은 글자마다 블러와 어둠 속에서 나타납니다. 사진 편집기의 저장(저장 → 저장 중 → 저장됨 ✓)과 스캔의 PDF로 저장에 쓰입니다.
- **히스토그램, 렌즈 얼룩 감지**: 없습니다.
- **비디오 편집 미리보기**: 색 보정은 GPU 효과(Media3)로 미리 봅니다. 기기가 효과 파이프라인을 지원하지 않으면 근사 색 행렬로 미리 보고, 내보낸 결과는 같습니다.
- **문서 스캔 OCR**: Google Play 서비스의 텍스트 인식 모델을 씁니다. 모델이 없거나 내려받는 중이면 PDF는 이미지만으로 저장됩니다(검색 불가).
- **QR·라이브 텍스트**: 미리보기 화면을 0.6초마다 읽습니다. 시스템 카메라 앱처럼 센서 스트림을 직접 쓰지 않으므로 인식까지 최대 1초 정도 걸릴 수 있습니다.
- **녹화 중 렌즈 전환**: 기기가 초광각·망원을 논리 카메라 하나로 묶어 제공하면 녹화 중에도 0.5×–망원 줌이 이어집니다. 렌즈가 별도 카메라로만 노출되는 기기에서는 녹화 중에 현재 렌즈의 줌 범위 안에서만 움직입니다(렌즈를 바꾸려면 세션을 다시 묶어야 해서 녹화가 끊깁니다).

---

## 6. 빌드와 설치

### iOS
- 요구 사항: Xcode 27 이상, iOS 27 SDK, iPhone(실기기).
- `SilentCamera.xcodeproj`를 열고 각 타깃(앱, CaptureExtension, Widgets)의 **Signing & Capabilities**에서 팀을 고릅니다. App Group과 번들 ID 접두어도 자신의 팀 기준으로 바꿉니다.
- 스킴 `SilentCamera`를 실기기에서 실행합니다.
- CI(`.github/workflows/ci.yml`)는 서명 없이 기기용과 시뮬레이터용 빌드를 하고, 시뮬레이터 스크린샷을 아티팩트로 올립니다.

### Android
```bash
cd android
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
- 요구 사항: JDK 17, Android SDK 36.
- CI(`.github/workflows/android.yml`)가 디버그·릴리스 APK와 에뮬레이터 스크린샷을 아티팩트로 올립니다.
- 테스트용 실행 인자(`--es mode photo|video|portrait|pano|slomo|timelapse|scan`, `--es ui controls|styles|pro|exposure|settings|scan-adjust|scan-review|scan-save|livetext-demo`)로 원하는 화면을 바로 띄울 수 있습니다.
- 단위 테스트: `./gradlew testDebugUnitTest` (파노라마 정합, 편집 색 처리·자르기·비디오 타임라인, 문서 검출·원근·화질 보정·PDF 구조).

### 자동 검증 현황 (GitHub Actions)

| 항목 | 결과 |
|---|---|
| iOS 기기용 빌드(서명 없음): 앱, 잠금 화면 확장, 위젯, 인텐트 | ✅ |
| iOS 시뮬레이터 빌드와 14개 화면 스크린샷 (사진, 비디오, 인물, 파노라마, 컨트롤, 스타일, 프로, 노출, 초점, 녹화 중, 시네마틱, 슬로모, 타임랩스, 설정) | ✅ (`SimulatedCamera` 합성 영상 사용) |
| Android 디버그 APK, 릴리스 APK(R8 축소) 빌드 | ✅ |
| Android 에뮬레이터(API 34, 가상 장면 카메라): 37개 화면 스크린샷, 크래시 없음 | ✅ |
| Android 에뮬레이터: Liquid Glass UI 렌즈(AGSL) 컴파일과 렌더링 — 카메라 컨트롤, 설정·컨트롤 시트(프로스트 표면), 뷰어 툴바, 편집기 | ✅ (SwiftShader 소프트웨어 GPU) |
| Android 에뮬레이터: GlassActionButton — 편집기 저장(물방울 분리 → 저장 중 스피너 → 저장됨 ✓ 후 닫힘), 스캔 PDF로 저장(물방울 → 진행 → PDF 저장됨 ✓) | ✅ |
| Android 에뮬레이터: 화면 셔터로 사진 촬영 → `DCIM/Camera`에 Motion Photo(Live)로 저장 (System 엔진) | ✅ |
| Android 에뮬레이터: 무음 Frame 엔진으로 사진 촬영 → Motion Photo(`MVIMG_…jpg`) 저장, XMP 오프셋과 내장 MP4 길이 일치 | ✅ |
| Android 에뮬레이터: 비디오 녹화 시작·정지 → MP4 저장 | ✅ |
| Android 에뮬레이터: 앱 안 사진 앱(보관함·모음·뷰어·정보), 사진·비디오 편집기 화면과 내보내기(`_edited.jpg`, 편집한 MP4 저장) | ✅ |
| Android 에뮬레이터: 문서 스캔 — 실시간 검출 화면, 모서리 편집, 원근 보정·그림자 제거 결과, 저장 시트, PDF(`Documents/Silent Camera`)와 페이지 JPG(`Pictures/Scans`) 저장 | ✅ |
| Android JVM 단위 테스트 29개 (파노라마 정합 3, 편집 알고리즘 10, 문서 검출·보정·PDF 16) | ✅ |
| QR 칩, 라이브 텍스트, PDF 검색 텍스트 층 (ML Kit 모델) | ⚠️ CI 에뮬레이터 이미지(`google_apis`)가 Play 서비스 모듈을 내려받지 못해 확인하지 못했습니다. 모델이 없을 때 앱이 멈추지 않고 이미지 PDF로 저장되는 것은 확인했습니다. |

APK는 Actions 실행 결과의 `silent-camera-apk` 아티팩트에서 받을 수 있습니다.

---

## 7. 시뮬레이터·에뮬레이터로 확인할 수 없는 항목 (실기기 체크리스트)

시뮬레이터에는 실제 카메라가 없습니다. iOS 시뮬레이터는 `SimulatedCamera`의 합성 프레임을 쓰고, Android 에뮬레이터는 가상 장면을 씁니다. 그래서 아래 항목은 **실기기에서 직접 확인해야 합니다.**

**무음**
- [ ] 무음 스위치를 켠 상태와 끈 상태 모두에서 사진, 연속 촬영, Live, 야간, 인물, 파노라마, 비디오 시작·종료, QuickTake, 슬로모, 타임랩스에 소리가 나지 않는지
- [ ] 한국·일본에서 구매한 기기에서 (iOS) Silent Frame 엔진이 자동 선택되는지, (Android) System 엔진이 비활성화되는지
- [ ] 음량 버튼, 카메라 컨트롤, AirPods 원격 셔터로 촬영할 때도 무음인지
- [ ] 잠금 화면, 제어 센터, 빠른 설정 타일에서 실행해 촬영해도 무음인지

**화질과 속도**
- [ ] 셔터 반응(누른 순간의 프레임이 저장되는지)과 연속 촬영 속도
- [ ] 저조도에서 다중 프레임 노이즈 감소와 야간 모드 스택 결과(흔들림, 고스트)
- [ ] 4K60, HDR, 120/240fps 슬로모, 시네마틱의 실제 지원 여부와 발열

**하드웨어 의존 기능**
- [ ] 렌즈 전환(0.5×/1×/2×/5×), 매크로 자동 전환, 플래시와 토치, 전면 화면 플래시
- [ ] 인물 심도 맵(듀얼 카메라, LiDAR, TrueDepth)과 Android 인물 분할 품질
- [ ] 파노라마 정합 품질(손떨림, 이동 속도 경고)
- [ ] Live Photo가 사진 앱에서 재생되는지, Android에서 Motion Photo로 인식되는지
- [ ] 위치 태그, EXIF(ISO, 셔터 속도, 초점 거리), HEIF/JPEG 저장
- [ ] Liquid Glass 굴절, 블러, 하이라이트의 실제 GPU 성능(Android 저사양 기기 포함)

---

## 8. 출처

**Apple**
- Liquid Glass 적용 가이드 — https://developer.apple.com/documentation/technologyoverviews/adopting-liquid-glass
- 커스텀 뷰에 Liquid Glass 적용 — https://developer.apple.com/documentation/swiftui/applying-liquid-glass-to-custom-views
- `glassEffect(_:in:)` — https://developer.apple.com/documentation/swiftui/view/glasseffect(_:in:)
- `GlassEffectContainer` — https://developer.apple.com/documentation/swiftui/glasseffectcontainer
- HIG Materials — https://developer.apple.com/design/human-interface-guidelines/materials
- `AVCapturePhotoOutput.isShutterSoundSuppressionEnabled` — https://developer.apple.com/documentation/avfoundation/avcapturephotooutput/isshuttersoundsuppressionenabled
- `AVCaptureEventSound` (하드웨어 버튼 캡처 사운드) — https://developer.apple.com/documentation/avkit/avcaptureeventsound
- LockedCameraCapture (잠금 화면 카메라 확장) — https://developer.apple.com/documentation/lockedcameracapture
- WWDC25 “Enhancing your camera experience with capture controls” — https://developer.apple.com/videos/play/wwdc2025/253/
- WWDC25 “Capture cinematic video in your app” — https://developer.apple.com/videos/play/wwdc2025/319/
- WWDC26 “Build a responsive camera app that launches quickly” — https://developer.apple.com/videos/play/wwdc2026/303/
- WWDC26 “Implement high resolution photo capture” — https://developer.apple.com/videos/play/wwdc2026/304/
- 렌즈 얼룩 감지 `AVCaptureCameraLensSmudgeDetectionStatus` — https://developer.apple.com/documentation/avfoundation/avcapturecameralenssmudgedetectionstatus
- Developer Forums: 셔터음 관련 심사 사례 — https://developer.apple.com/forums/thread/28451

**Android**
- CameraX 개요 — https://developer.android.com/media/camera/camerax
- `MediaActionSound.mustPlayShutterSound()` — https://developer.android.com/reference/android/media/MediaActionSound#mustPlayShutterSound()
- CameraX 고속(슬로모) 비디오 `HighSpeedVideoSessionConfig` — https://developer.android.com/reference/androidx/camera/video/HighSpeedVideoSessionConfig
- Camera2 Interop — https://developer.android.com/reference/androidx/camera/camera2/interop/Camera2Interop
- Motion Photo 형식 — https://developer.android.com/media/platform/motion-photo-format
- ML Kit 셀피 분할 — https://developers.google.com/ml-kit/vision/selfie-segmentation/android
- ML Kit 텍스트 인식 v2 (한국어) — https://developers.google.com/ml-kit/vision/text-recognition/v2/android
- ML Kit 바코드 스캔 — https://developers.google.com/ml-kit/vision/barcode-scanning/android
- Media3 Transformer (비디오 편집·내보내기) — https://developer.android.com/media/media3/transformer
- Media3 ExoPlayer — https://developer.android.com/media/media3/exoplayer
- Coil 3 (이미지 로딩) — https://coil-kt.github.io/coil/
- Telephoto (확대·축소 이미지 뷰어) — https://github.com/saket/telephoto
- MediaStore (공유 저장소 저장) — https://developer.android.com/training/data-storage/shared/media

**문서 스캔 알고리즘**
- Z. Zhang, L. He, “Whiteboard scanning and image enhancement”, Digital Signal Processing 17(2), 2007 — 원근 사진에서 실제 종이 비율 추정
- J. Canny, “A Computational Approach to Edge Detection”, IEEE TPAMI, 1986
- N. Otsu, “A Threshold Selection Method from Gray-Level Histograms”, IEEE TSMC, 1979
- R. O. Duda, P. E. Hart, “Use of the Hough Transformation to Detect Lines and Curves in Pictures”, CACM, 1972
- PDF 1.4 규격(ISO 32000) — 보이지 않는 텍스트(렌더링 모드 3)와 ToUnicode CMap으로 검색 가능한 PDF 구성
- Backdrop (Compose 유리 효과 라이브러리) — https://central.sonatype.com/artifact/io.github.kyant0/backdrop
- Liquid Glass UI (렌즈 셰이더와 GlassActionButton의 원본, MIT) — https://liquidglass.onemorethink.dev · https://github.com/bilalgursen/liquid-glass. 눌렀을 때의 LIGHT 수치는 원본이 밝힌 대로 Glass HQ liquid-glass 0.0.2(MIT, https://github.com/Glass-HQ/liquid-glass)에서 왔습니다. 고지문은 `android/THIRD_PARTY_NOTICES.md`에 있습니다.
