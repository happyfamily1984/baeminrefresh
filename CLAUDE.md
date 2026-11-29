# 배민리프레시 — 새 세션 인수인계

현재 버전: **1.39.0 (versionCode 76)** · 패키지 `com.baeminrefresh.app` · minSdk 26 / targetSdk 35 · Kotlin · View 기반(Compose 아님)

## 0. 먼저 읽기 — 사용자와 일하는 방식

- 사용자는 한국어, **쉬운 말**로 답한다. 결과는 "무엇이 바뀌었나 / 쓰는 법 / 알아둘 점" 순으로 짧게.
- **기기 테스트는 사용자가 직접** 한다. 이 환경에는 안드로이드 SDK도 기기도 없다 → 로컬 빌드 불가, **GitHub Actions 빌드 성공까지만 확인**하고 "기기에서 확인 필요"라고 분명히 말한다. 확인 못 한 것을 된다고 하지 않는다.
- 큰 기능은 **계획을 먼저 정리해 컨펌받고** 시작한다(폰 최적화 때 그렇게 함). 작은 수정·버그는 바로 한다.
- 사용자가 작업 도중 메시지를 끼워 넣는 일이 잦다("[Request interrupted by user]"). 추가 요청은 같은 턴에 반영한다.
- PR은 사용자가 요청하기 전에는 만들지 않는다.
- 하지 않는 것(정책·보안): 배민커넥트 화면 자동 캡쳐/읽기, 외부 사이트 대리 로그인·스크래핑.
- `Features.PEE` = 개인용 워터 타이머 플래그(공개 배포 시 false). 건드릴 때 주의.
- 사용자 공통 규칙(모든 앱): 뒤로가기 = 이전 동작(선택 모드·수정 중·열린 창) 취소 또는 이전 화면. 첫 화면에서 뒤로가기 = "앱을 종료하겠습니까?" → "예"면 종료.
- `docs/rebuild-prompt.md` = 이 앱을 처음부터 다시 만드는 Claude Code 프롬프트(워터 기능·일기장 연동·개인 키 제외판, 사용자가 요청해서 만든 것). 기능을 크게 바꾸면 같이 고쳐 둘 것.

## 1. 저장소 · 브랜치 · 배포

- 저장소 `happyfamily1984/baeminrefresh`. **기본 브랜치는 `ccr-6a53d790-1wzl37`**.
- GitHub Actions(`.github/workflows/build.yml`)가 push마다 릴리스 APK를 빌드한다. **릴리스(latest 링크) 게시는 기본 브랜치에 push할 때만** 된다. 다른 브랜치는 아티팩트만 만든다.
  - 그래서 세션이 다른 브랜치를 배정해도, 사용자에게 줄 빌드는 **기본 브랜치에도 push**해야 한다. (지금까지는 `git push origin HEAD:ccr-6a53d790-1wzl37` + 세션 브랜치 둘 다 push함)
- 받는 링크(항상 최신): https://github.com/happyfamily1984/baeminrefresh/releases/latest/download/BaeminRefresh.apk
  기존 앱 위에 덮어 설치 = 업데이트. 서명키는 GitHub Secret(`SIGNING_KEYSTORE_BASE64`, `SIGNING_PASSWORD`)로 CI가 주입.
- **작업 절차**: 코드 수정 → `app/build.gradle.kts`의 `versionCode`/`versionName` 올림 → commit → push → Actions 성공 확인 → 링크 전달.
- 빌드 결과 확인(스크립트로 폴링):
  `gh api "repos/happyfamily1984/baeminrefresh/actions/runs?branch=ccr-6a53d790-1wzl37&per_page=1" --jq '.workflow_runs[0] | .status+" "+(.conclusion//"")+" "+.head_sha'`
  (`gh api`는 동작함. GitHub MCP는 가끔 연결 실패. 검색은 `gh api -X GET search/...`.) 빌드는 보통 2~3분.
- push가 503이면 2·4·8·16초 백오프로 재시도.
- 커밋 메시지는 한국어, 끝에 시스템이 지정한 `Co-Authored-By` / `Claude-Session` 줄.

## 2. 코드 구조 (`app/src/main/java/com/baeminrefresh/app/`)

| 파일 | 역할 |
|---|---|
| `FloatingService.kt` (~2000줄) | 플로팅 버튼 전부. `Bubble` 클래스, `buildAll()`, 드래그/스냅/겹침, 탭·길게 누르기, 폴더, 음성 입력, 통화 증폭 버튼, 최적화 버튼 |
| `RestartAccessibilityService.kt` | 접근성: 앱 정보→강제 중지→확인(재시작/`forceStopOnly`), 입력창 찾아 붙여넣기(음성), 화면 캡쳐, 카카오 T 픽커 팝업 닫기, 알림창 '모두 지우기', 전원 메뉴, 통화 증폭용 삼성 '추가 음량' 켜기 |
| `Prefs.kt` | SharedPreferences 전부(`baemin_refresh`). 스티커/재시작앱/폴더는 JSON. `Folder`, `Sticker` 데이터 클래스 |
| `MainActivity.kt` + `res/layout/activity_main.xml` | 설정 화면(카드들). 실험실 카드들이 아래쪽 |
| `CallVolume.kt` | 통화 증폭: 통화 음량 최대 + 삼성 추가 음량 + LoudnessEnhancer(최대 +9dB) + Visualizer로 효과 감지 |
| `PhoneOptimizer.kt` | 폰 최적화 엔진(object). 대상 자동 선택, 보호 목록, 강제 중지 반복, 알림 지우기, 결과 토스트 |
| `FolderPickerActivity.kt` | 폴더 더블탭 시 뜨는 투명 앱 선택 창(여러 앱 체크 → 스티커로 만들어 폴더에 넣음) |
| `TargetApps.kt` | 실행 가능한 앱 목록, 배민커넥트/카카오 T 픽커 감지 점수 |
| `DiaryLink.kt` | 일기장 앱(`io.github.happyfamily1984.diary`, 저장소 `happyfamily1984/diary-app`) 연결: 명령 보내기(provider call), 화면 열기 인텐트 |
| `ReplyAi.kt` | 답변 추천: APK에 암호화되어 든 제미나이 키 풀기(`unlock`), 모델·키 순차 시도(`suggest`), 프롬프트 |
| `KeepAlive.kt` | 배민커넥트 꺼짐 방지: 15초마다 꺼짐 감지(FLAG_STOPPED 전환 / 화면 밖에서 FGS 멈춤) → 다시 켜고 보던 앱으로 복귀. 1분 1회·30분 6회 제한 |
| `ScreenRecordActivity.kt` | 화면 녹화 허용 창(MediaProjection 동의)만 띄우는 투명 화면 → `FloatingService.ACTION_SCREENREC_START` |
| `BootReceiver.kt`, `Features.kt` | 부팅 시 자동 시작 / 기능 플래그 |

### 꼭 알아둘 설계 규칙

- **스티커 앱 아이디**: 일반 `패키지` · 다른 프로필(업무) `패키지@프로필번호` · **멀티로그인 개인용 복제본 `mlp:<가상사용자번호>:<패키지>`**(1.37.0). 복제본 목록은 `content://com.happyfamily1984.multilogin.personal.clones`(열 pkg/user/title), 실행은 그 앱의 `ShortcutLaunchActivity`(extra `pkg`, `user`). 코드는 `TargetApps.isClone/cloneApps/launchClone`.
- **버튼 키 체계(폴더용)**: `"main"`(기본 재시작) · `"rapp:<pkg>"` · `"sticker:<pkg>"` · `"capture"` · `"voice"` · `"pee"` · `"optimize"` · `"diary"` · `"idea"`(일기장 쓰기) · `"reply"`(답변 추천) · `"screenrec"`(화면 녹화) · `"volup"` · `"voldown"`(볼륨 버튼). 통화 증폭 버튼(`callBoost`)은 통화 중에만 뜨는 임시 버튼이라 폴더 불가. 새 버튼을 추가하면 `Bubble.key`, `validFolderKeys()`, `addBubbleByKey()`, `Prefs.savedPosOfKey/setSavedPosOfKey`, `savedPosOf`, `savePositionAt`, `onBubbleTapped`, `onLongPress`, `applyAppearance`, `buildAll`, 폴더 만들기 목록(`MainActivity.showFolderCreator`)을 모두 손봐야 한다.
- **재진입 주의**: prefs 리스너(`onSharedPreferenceChanged`)는 메인 스레드에서 **동기**로 `buildAll()`을 부른다. `buildAll()` 안에서 prefs를 쓰면 중첩 재구성이 일어나므로, 정리 저장은 `peeHandler.post{}`로 미룬다(`refreshFolders` 참고).
- **폴더**: 닫힌 폴더의 멤버는 `hiddenByFolder(key)`로 각 `addXxxBubble()` 맨 앞에서 건너뜀. 펼치면 멤버 버블을 만들고 `layoutFolder()`가 폴더 바로 아래(공간 없으면 위)에 세로로 세움. 펼친 멤버는 `inFolder>=0`이라 위치 저장 안 함, 세로로만 끌어 순서 변경(`reorderFolderMember`). 폴더 탭 0.28초 지연 후 더블탭 판정. 길게 0.6초=반응, 1.5초=폴더 풀기(`dissolveFolder`).
- **오버레이**: 접근성 연결 시 `TYPE_ACCESSIBILITY_OVERLAY`(통화 화면 위에도 보임), 아니면 `TYPE_APPLICATION_OVERLAY`. `refreshOverlayType()`.
- **길게 누르기 규칙**: 일반 아이콘=삭제/숨김, 배민리프레시 기본 버튼=앱 열기, 물방울=워터모드 토글, 폴더=1.5초 풀기, 최적화 버튼=삭제, 일기장 📖·💡=일기장 앱 최근 페이지 열기, 통화 증폭 버튼=켜기/끄기.
- **접근성 설정 XML**: `res/xml/*access*.xml` — `canPerformGestures`, `flagRetrieveInteractiveWindows` 켜져 있음(탭·창 목록 필요).

## 3. 기능 · 버전 이력 요약

- 1.18.x 이전: 플로팅 재시작 버튼, 앱 스티커, 리프레시 앱, 드래그/스냅/겹침 방지, 실험실(가로모드·캡쳐·음성), 워터 타이머.
- 1.19.0 가로모드 일시정지가 **플로팅 아이콘 전체**로 확대(실험실 토글), 배민리프레시 버튼 길게=앱 열기.
- 1.19.1~1.20.1 음성 입력 개선: 입력창 찾기 강화(모든 창 검색), 유튜브 재생 중 실패 줄이기(독점 오디오 포커스, 소리 멈춤 대기, 자동 재시도), 끊겨도 계속 듣기 + **모아서 한 번에 입력**, 재시작 효과음 음소거.
- 1.21~1.22 아이콘 30% 축소(기본 40), 크기 메뉴(작게30/보통40/크게50 + 슬라이더 24~100), **아이콘 사이 간격** 슬라이더(0~30).
- 1.23.x 실험실 **카카오 T 픽커 알림 자동 닫기**(1~10초): 거리 글자(예 `8.8km`)가 있는 작은 팝업을 찾아 X 탭. 버튼 글자(상세보기/제휴오더 상세/수락)에 의존하지 않음. 수락·상세·거절·배차는 절대 안 누름.
- 1.24~1.25 실험실 **통화 증폭**: 통화 중에만 뜨는 버튼(탭=켜기/끄기, 초록=증폭/주황=확인 중/빨강=효과 확인 안 됨/회색=끔), 세기 0~100. (사용자 확인: "된다")
- 1.26 **폴더**(설정 화면 "📁 폴더" 카드에서 만들기), 1.27 폴더 더블탭=앱 추가, 폴더 안 순서 변경; 음성: 중간 결과 보존·신뢰도 선택·배달 용어 힌트·오프라인 우선 옵션.
- 1.28.x 실험실 **폰 최적화**(주황 ⚡버튼: 평소 주황 → 진행 중 노랑+`n/m` → 끝나면 파랑). 최근 24시간 쓴 앱 중 보호 목록 밖을 자동 선택 → `killBackgroundProcesses` → (옵션, 기본 켜짐) 접근성 강제 중지(`FLAG_STOPPED`인 앱은 건너뜀) → (옵션, 기본 켜짐) 알림창 모두 지우기 → 쓰던 앱으로 복귀 → 메모리 전/후 토스트. 상태 표시(메모리·저장공간·재부팅 후 경과, 3일 이상이면 권유), 전원 메뉴 열기, 보호 앱 목록 편집, 사용 기록 접근 권한 안내.
  - 기본 보호 앱(이름 키워드): 이 앱, 배민커넥트, 카카오 T 픽커, 쿠팡이츠, 클로드, MUSE, 피클, ChatGPT, 네이버지도, 유튜브, 유튜브 뮤직, 전화·문자. 항상 보호: 스티커/재시작앱/지정 앱, 키보드, 홈, 접근성·알림접근 앱, 시작 시 보던 앱, 30분 안에 포그라운드 서비스를 쓴 앱.
- 1.29.0 실험실 **일기장 쓰기**: 켜면 📖 일기 · 💡 아이디어 버튼이 다른 버튼과 같은 규칙(벽 붙이기·크기·간격·폴더)으로 뜬다. 탭=녹음 시작/끝, 길게=일기장 앱 최근 일기/아이디어 페이지. 색: 보라/주황 → 녹음 중 빨강 → 보내는 중 파랑.
  - 버튼만 배민리프레시가 그리고 **녹음·전송은 일기장 앱**이 한다(일기장 앱 2.4 이상 필요, `diary-app`의 `LinkProvider.java`). 통로: `content://io.github.happyfamily1984.diary.link` 에 `call("attach"|"detach"|"toggle"|"state")` — 일기장 앱은 호출한 앱이 `com.baeminrefresh.app`일 때만 받는다. 상태는 일기장 앱이 `io.github.happyfamily1984.diary.STATE` 방송으로 알려 준다.
  - 연결 중(`hosted`)에는 일기장 앱의 자기 버튼이 숨겨지고, 기능을 끄거나 플로팅 서비스가 끝나면 `detach`로 되돌린다.
  - 일기장 앱의 녹음 서비스가 꺼져 있으면(재부팅 직후 등) `toggle`이 `need_open`을 돌려주고, 일기장 앱 화면을 `record` extra로 잠깐 열어 녹음을 시작한 뒤 뒤로 물러난다(마이크 포그라운드 서비스는 앱이 보일 때만 시작 가능).
  - 폰 최적화: 기능이 켜져 있으면 일기장 앱은 항상 보호.
- 1.30.0 실험실 **답변 추천**(청록 💬버튼, 진행 중 노랑): 텔레그램·카카오톡 대화방에서 탭 → 접근성(`readChat`)으로 화면 글자를 위→아래로 읽음(말풍선 위치로 `[오른쪽]`=나/`[왼쪽]`=상대 표시, 입력창 아래는 제외) → 제미나이 → 입력창 글을 통째로 교체(`setChatInput`, 전송 안 함). 같은 화면에서 다시 누르면 앞의 추천(최대 5개)과 다른 답. 입력창에 쓰던 글은 초안으로 넘김. 길게=버튼 삭제. 아이콘 간격 최대 30→120.
  - **키 보관**: GitHub Secret `GEMINI_API_KEYS`(여러 개는 줄바꿈·쉼표) + `GEMINI_KEYS_PASSWORD`. `app/build.gradle.kts`가 빌드 때 PBKDF2(30만 회)+AES-GCM으로 암호화해 `BuildConfig.GEMINI_KEYS_ENC`에 넣는다(저장소·APK가 공개라 평문 금지). 폰에서는 실험실 카드에 비밀번호를 한 번 입력(Prefs에 저장). Secret이 없으면 빈 문자열 → 기능이 "키 없음"으로 안내. **비밀번호·키를 저장소/커밋/문서에 적지 말 것.**
  - 모델 순서(`ReplyAi.MODELS`, 사용자 지정): `gemini-3.1-flash-lite` → `gemini-3.5-flash-lite` → `gemini-flash-lite-latest` → `gemini-3.8-flash`. 404·기타 400=다음 모델, 401/403/429/5xx·키 오류=다음 키. 마지막에 성공한 조합을 먼저 시도.
- 1.31.0 답변 추천 다듬기: ① 카톡·텔레그램은 **짧은 대답·인사·추임새만**(새 정보·약속·의견 생성 금지, 모르면 "확인해 보고 말씀드릴게요"). ② **스레드(`com.instagram.barcelona`) 답글** 지원 — 같은 💬버튼. 답글 칸 안내 글자 "X님에게 답글 남기기"(영문 "Reply to X")에서 상대 아이디를 얻고, 화면에서 그 아이디(입력칸에 가장 가까운 것) **바로 아래 본문만** 읽음(`readThread`): 같은 줄의 시간·커뮤니티 표시, 이미지 설명(contentDescription), 링크 미리보기(도메인부터), 좋아요 수, '활동 보기', 다음 사람 아이디는 제외. 스레드 답글은 공감·의견·이어 갈 질문 1~3문장(사실 지어내기·욕설 금지). 답글 칸이 접혀 있으면 눌러 펼친 뒤 입력(`fillReply`, 0.7초×3회).
- 1.31.1 스레드: 아이디 칸이 정확히 같은 글자가 아닐 때("아이디 16시간"처럼 붙은 칸, 설명(contentDescription)에만 있는 아이디, 아이디·본문이 한 칸에 합쳐진 경우)도 찾게 함. 그래도 못 찾으면 토스트에 "화면에서 찾은 글자: …"(입력칸 위쪽 8개)를 보여 줌 → 사용자가 보내 주면 그 형태에 맞추면 된다.
- 1.32.0 실험실 **배민커넥트 꺼짐 방지**(🛡️ 카드). A: 배민커넥트·배민리프레시 배터리 최적화 상태 표시(`isIgnoringBatteryOptimizations(pkg)`), 앱 정보(배터리→제한 없음)·삼성 절전 예외(`com.samsung.android.lool` BatteryActivity, 안 되면 최적화 목록)·사용 기록 접근 바로가기. B(토글): `KeepAlive`가 FloatingService와 함께 돌며 15초마다 ① FLAG_STOPPED가 false→true ② UsageEvents FOREGROUND_SERVICE_STOP이 배민커넥트 화면 밖에서 발생(그 뒤 다시 START 없음) 이면 런치 인텐트로 다시 켜고 1.8초 뒤 보던 앱(`resumeApp`, 런처면 홈)으로. 화면 꺼짐·잠금이면 복귀 생략. 우리 재시작(`onRestartTapped`, 접근성 `setState`→`lastBusyAt`)·폰 최적화 중/직후 45초, 설정 앱이 앞에 있을 때는 안 함. 1분 1회·30분 6회 넘으면 "배터리 설정 확인" 토스트.

- 1.33.0 **꺼짐 기록**: `KeepAlive`가 토글과 상관없이(플로팅 서비스 동안) 꺼짐을 감지할 때마다 시각·종류(강제 중지됨/상시 알림 멈춤)·보던 앱·남은 메모리(부족 여부)·화면·배터리·절전 모드·처리 결과를 `Prefs.keepAliveLog`(JSON, 최대 60개)에 남김. 카드에 요약, "📋 꺼짐 기록 보기"(복사·지우기). **워터 모드 연동**(1.33.1에서 반대로 바꿈): `Prefs.waterModeEnabled` setter가 `KEY_KEEPALIVE_ENABLED`를 **반대 값**으로 저장 — 워터 모드 켬=배달 끝 → 꺼짐 방지 끔, 워터 모드 끔=배달 중 → 꺼짐 방지 켬. 꺼짐 방지 토글을 따로 바꾸는 것도 가능.
- 1.34.0 **음성 입력 = 제미나이 받아쓰기**(기본 켜짐, `Prefs.voiceGemini`, 실험실 "🎙 음성 입력: 제미나이로 받아쓰기" 카드): 탭 → `MediaRecorder`(AAC_ADTS 16kHz 모노 32kbps)로 `filesDir/voice_pending/<ts>.aac`에 녹음(버튼에 분:초, 빨강), 다시 탭 → `ReplyAi.transcribe`(노랑) → `insertText`(없으면 클립보드). 최대 2시간. 12MB 이하는 inlineData, 넘으면 Files API 재개 업로드(`uploadFile`) 후 fileData. 받아쓰기 프롬프트: 들린 말만·군말 제거·숫자 정리·배달 용어 힌트(`VOICE_HINTS`)·말 없으면 `[없음]`. 실패하면 파일을 남기고 다음 탭에 먼저 다시 보냄. 녹음 중 FGS 타입에 MICROPHONE 추가(`startAsForeground(withMic)`, 실패하면 specialUse만). 비밀번호 없거나 키 없으면 예전 폰 음성 인식으로. 모델·키 순차 시도는 `runTries`로 답변 추천과 공유(받아쓰기 readTimeout 5분).
  - **확인 필요**: 다른 앱 위에서 녹음이 실제로 되는지(안드로이드 14+ 마이크 백그라운드 제한 — 접근성 서비스가 붙어 있으면 되는 것으로 예상하지만 미확인), 긴 녹음(10분+) 받아쓰기 시간·잘림.

- 1.35.0 실험실 **화면 녹화**(⏺ 버튼, 짙은 회색): 탭 → `ScreenRecordActivity`가 허용 창 → `FloatingService.startScreenRec`: FGS를 `mediaProjection`(+마이크 옵션, +specialUse) 타입으로 올린 뒤 `getMediaProjection` → `MediaRecorder`(H.264 mp4, 화면 비율 긴 쪽 ≤1920, 30fps, 8Mbps, 옵션 시 마이크 AAC) → MediaStore `Movies/배민리프레시`(IS_PENDING). 녹화 중 `buildAll()`은 버튼을 모두 숨김(`screenRecording`), 옵션 "■ 정지 버튼 남기기"가 켜졌거나 알림이 꺼져 있으면 반투명 정지 버튼만. 끝내기: 녹화 알림 '■ 녹화 끝내기'(ACTION_SCREENREC_STOP) / 화면 꺼짐(SCREEN_OFF 리시버) / 정지 버튼 / 시스템이 멈춤(MediaProjection.Callback.onStop). 허용 창이 찍히지 않게 0.5초 뒤 녹화 시작. 저장 후 '녹화를 저장했어요' 알림(누르면 재생). 안드로이드 10 이상.

- 1.36.0 **멀티 프로필(업무 프로필) 앱 스티커**: 스티커 고르기·폴더 더블탭 앱 추가 목록에 다른 프로필 앱도 나옴(이름 끝 💼, 💼 표시 아이콘). 저장 형식 `Sticker.packageName = "패키지@프로필번호"`(UserManager serial), 폴더 키 `sticker:패키지@번호`. 아이콘·이름·실행은 `TargetApps.iconOf/labelOfId/launch`(LauncherApps `getActivityList`·`startMainActivity`, 프로필이 일시 중지면 `requestQuietModeEnabled(false)`로 켜기 요청). 프로필이 꺼져 있을 땐 스티커를 지우지 않고 건너뜀. 재시작 앱(`rapp:`)·폰 최적화 등은 내 프로필 앱만.
- 1.36.1 **화면이 완전히 켜졌을 때만 버튼 표시**: `buildAll()`이 `screenFullyOn()`(isInteractive && !isKeyguardLocked)이 아니면 버튼을 안 올림 → 화면 꺼짐·Always On Display·잠금화면에서 숨김(통화 중 잠금화면이면 통화 증폭 버튼만). SCREEN_OFF/SCREEN_ON/USER_PRESENT 리시버(`screenStateReceiver`)로 다시 그림. 화면 녹화 중 화면이 꺼지면 녹화는 원래대로 끝남.
- 1.36.2 **통화 증폭 고침**(사용자: "계속 실패"): ① '추가 음량' 버튼을 통화 시작 20초만이 아니라 **통화 내내 통화 화면이 보일 때마다** 찾음(`callScreenVisible`), 라벨 후보 확대(`EXTRA_VOLUME_LABELS`) ② 3번 못 찾으면 통화 화면 '더보기(⋮)' 메뉴를 한 번 열어 그 안에서 찾고, 없으면 메뉴만 뒤로 닫음(`trySamsungExtraVolumeViaMenu`, 통화마다 1회) ③ 그래도 못 찾으면 통화 화면 버튼 글자(숫자 든 글자 제외)를 `Prefs.callBoostDebug`에 남겨 설정 카드에 표시(길게 복사) ④ **영상통화 제외**: `CameraManager.AvailabilityCallback`으로 카메라 사용 중이면 통화로 보지 않음(버튼·증폭 없음).
- 1.37.2→1.37.3 통화 증폭을 스피커폰 전환/이어폰 음량 방식으로 바꿨다가 **사용자가 "둘 다 별로, 막힌 걸 뚫지 않는 이상"이라 해서 되돌림**(1.37.3 = 1.37.1과 같은 동작). 일반 전화 소리를 앱이 직접 증폭하는 건 루팅 없이는 불가 → 다시 제안하지 말 것. 스피커폰 자동 전환도 원하지 않음.
- 1.38.0 실험실 **볼륨 + / − 버튼**(남색, 글자 "+"·"−"): `Bubble.volume`(+1/−1), 키 `volup`/`voldown`, 위치는 `Prefs.diaryPos("volup"/"voldown")`, 처음엔 오른쪽 벽 높이 35%에 + 위·− 아래로 붙여 배치. 탭 = `adjustSuggestedStreamVolume(ADJUST_RAISE/LOWER, USE_DEFAULT_STREAM_TYPE, FLAG_SHOW_UI)`(하드웨어 볼륨 키와 같은 동작), 길게 = 둘 다 지움(토글 끔). 폴더 안에서 눌러도 폴더를 닫지 않음(연속으로 누르게).
- 1.39.0 **캡쳐·화면 녹화 저장 화질**(설정 "🗜 캡쳐·화면 녹화 저장 화질" 카드, `Prefs.mediaQuality` 0=고화질/1=보통/2=저용량, **기본 저용량**): 캡쳐 = 고화질 PNG 원본 / 보통 JPEG 90 원본 / 저용량 가로 ≤720 JPEG 75(`saveScreenshot`). 녹화 = 고화질 긴 쪽 1920·30fps·8Mbps·음성 128k / 보통 1280·30fps·3Mbps·64k / 저용량 960·24fps·1.2Mbps·64k, 크기는 16의 배수(`startScreenRec`).

## 4. 기기 검증 상태 (중요)

- **사용자가 된다고 확인**: 기본 플로팅/재시작, 통화 증폭, (음성은 "일단 이걸로 써볼게").
- **아직 결과를 못 들은 것 — 다음에 물어볼 것**:
  1. **알림창 모두 지우기(1.28.2)**: 이전 방식(알림 접근 서비스)이 "안 된다"고 해서 접근성으로 '모두 지우기' 버튼을 직접 누르는 방식으로 교체함. 실패하면 토스트에 "화면에서 찾은 글자: …"가 나오니 그 글자를 받아 `isClearAllNode()`를 그 폰 라벨에 맞추면 된다.
  2. **폰 최적화 전체**: 대상 선택·강제 중지·복귀·결과 문구가 실제로 자연스러운지.
  3. **폴더**(펼침 위치, 더블탭 앱 추가, 순서 바꾸기, 1.5초 풀기).
  4. **카카오 T 픽커 자동 닫기** 1.23.2(수락 버튼 팝업 대응) 결과.
  5. 음성 "오프라인 우선" 옵션이 체감에 도움이 되는지.
  6. **일기장 쓰기(1.29.0)**: 탭 녹음/색 변화, 재부팅 뒤 첫 탭(일기장 앱이 잠깐 열렸다 닫힘), 길게 누르기, 일기장 앱 자기 버튼 숨김/복귀.
  8. **배민커넥트 꺼짐 방지(1.32.0)**: 배민커넥트가 운행 중 상시 알림(포그라운드 서비스)을 쓰는지(안 쓰면 ②는 못 알아챔), 실제로 꺼졌을 때 다시 켜지고 복귀하는지, 엉뚱하게 다시 켜는 일은 없는지, 삼성 절전 예외 버튼이 열리는지.
  9. **화면 녹화(1.35.0)**: 허용 → 버튼 숨김 → 녹화 → 알림/화면 끄기로 종료 → 갤러리 저장·재생, 마이크 옵션, 정지 버튼 옵션, 안드로이드 14+ "앱 하나만 녹화" 선택 시 동작.
  10. **멀티 프로필 스티커(1.36.0)**: 업무 탭 앱이 목록에 나오는지, 스티커 탭으로 업무 앱이 열리는지, 폴더에 넣기.
  11. **볼륨 버튼(1.38.0)**: 음악·통화·평소에 각각 맞는 소리가 조절되는지, 볼륨 창이 뜨는지, 위아래 붙이기·폴더.
  12. **저장 화질(1.39.0)**: 저용량 캡쳐 글씨가 읽을 만한지, 저용량 녹화 화질·용량, 16의 배수 크기로 바꾼 뒤 녹화가 잘 되는지.
  7. **답변 추천(1.30.0~1.31.0)**: 스레드 답글 화면에서 상대 글만 정확히 읽히는지·접힌 답글 칸이 펼쳐져 입력되는지, 텔레그램/카톡에서 대화가 제대로 읽히는지(특히 텔레그램은 말풍선을 직접 그려서 접근성 글자가 다를 수 있음), 나/상대 구분, 입력창 교체, 답변 품질·속도, 실패 시 토스트 문구.

### 휴대폰 교체 후 다시 할 일 (2026-11 사용자 폰 교체 예정)
- 새 폰에 APK 설치 → 다른 앱 위에 표시·접근성·알림·마이크·사용 기록 접근·배터리 최적화 제외를 다시 허용.
- 실험실 '답변 추천' 칸에 제미나이 **비밀번호 다시 입력**(비밀번호 자체는 사용자가 기억/보관, 저장소에 적지 않음). GitHub Secret(`GEMINI_API_KEYS`, `GEMINI_KEYS_PASSWORD`, 서명 키)은 저장소에 남아 있어 그대로.
- 폰 안에만 있던 것(스티커·폴더·버튼 위치·꺼짐 기록·못 보낸 녹음·실패 기록)은 옮겨지지 않을 수 있음(`allowBackup=true`라 삼성 스마트 스위치/구글 백업으로 옮겨질 수도 있음). 안 옮겨지면 다시 설정.
- **업무 프로필 스티커(`패키지@번호`)·멀티로그인 복제본 스티커(`mlp:번호:패키지`)는 새 폰에서 번호가 바뀌어 안 열릴 수 있음** → 지우고 다시 추가.
- 일기장 앱도 새 폰에 설치(https://github.com/happyfamily1984/diary-app/releases/download/apk/diary.apk) 후 배민리프레시 '일기장 쓰기'를 껐다 켜기.

## 5. 알려진 한계 · 사용자에게 이미 설명한 것

- **음성 인식(예전 방식, 1.34.0부터는 제미나이 받아쓰기가 기본)**: 시스템 `SpeechRecognizer`는 말이 1~2초 멈추면 스스로 끝나고, 재시작 틈에 말이 샐 수 있다(앱이 못 고침). 앱은 자동 재시작 + 결과를 모아 마지막에 한 번에 입력. **근본 해결안(제안했고 사용자가 보류)**: 앱이 직접 녹음 → 파일 임시저장 → 클라우드 음성 인식 API(API 키·비용·음성 외부 전송 필요)로 변환. 사용자가 원하면 그때 진행.
- **강제 중지 부작용**: 강제 중지된 앱은 사용자가 다시 열기 전까지 푸시 알림이 안 온다(안드로이드 정책). 알림을 받아야 하는 앱(카카오톡 등)은 보호 목록에 넣거나 "깊게 정리"를 꺼야 한다고 안내함.
- **알림 지우기**는 지금 떠 있는 알림만 지움(알림 설정은 안 건드림). 상시 알림은 남음. 배민커넥트/쿠팡이츠의 새 주문 알림도 같이 지워진다고 안내함.
- 안드로이드는 다른 앱 메모리를 직접 비우는 걸 허용하지 않아 "앱 종료"로만 가능 → 체감 효과 제한적, 재부팅이 가장 확실하다고 안내함.
- 폰 최적화 선택 기능 B(삼성 기기 케어 연동)·C(자동 주기 실행)는 **사용자가 제외**함.
- 통화 증폭: **일반 전화 소리는 앱이 직접 증폭 불가**(통신 칩 경로, 루팅 없이는 못 뚫음 — 사용자에게 설명함). 지금은 음량 최대 + 삼성 '추가 음량' 자동 켜기 + 증폭기(인터넷 전화용)뿐. 사용자는 스피커폰 전환·이어폰 음량 방식은 원하지 않음.

## 6. 다음에 할 만한 일 (사용자 요청 아님 — 필요 시 제안)

- 위 4번 항목 검증 결과에 따른 버그 수정(특히 알림 지우기 라벨, 최적화 안정성).
- 폴더: 펼친 폴더에서 버튼을 **꺼내는** UI(지금은 폴더 풀기만 가능), 폴더 이름/색 구분.
- `README.md`는 초기 버전(재시작 버튼만) 기준이라 오래됨. 필요하면 현재 기능에 맞게 갱신.
- `docs/TODO.md`에 사용자가 "다음 업데이트 때 반영하자"고 한 메모를 적어 둔다(지금은 비어 있음).
