# 분양수첩 (시험판)

분양 상담사를 위한 손님 수첩입니다. 웹(bunyang-sucheop.vercel.app)과 안드로이드 앱이 같은 화면을 씁니다.

## 폴더 구성

| 위치 | 하는 일 |
| --- | --- |
| `index.html` | 앱 화면 전체 (빌드 과정 없음). 손님 기록은 각자 폰에만 저장 |
| `api/call-summary.mjs` | 통화 녹음 → 글 → 손님 카드 요약 (Groq). 녹음·글은 저장하지 않음 |
| `android-app/` | 안드로이드 앱 (Capacitor). 위 웹 화면을 불러와 보여 줌 |
| `android-app/android/app/src/main/java/.../CallRecordingsPlugin.java` | 갤럭시 통화 녹음 찾기·읽기, 백업·명함·달력 파일 저장 |
| `.github/workflows/android.yml` | `android-app/`이 바뀌면 APK를 만들어 Releases(`app-latest`)에 올림 |
| `sw.js`, `manifest.webmanifest` | 웹에서 홈 화면에 추가해 쓸 때 필요 |

## 바꾸는 방법

- 화면(`index.html`)만 고치면 main에 올리는 순간 Vercel에 배포되고, 앱은 다시 열면 바로 바뀝니다. 앱을 새로 설치할 필요가 없습니다.
- `android-app/` 안을 고치면 GitHub Actions가 새 APK를 만듭니다. 이때는 새 APK를 설치해야 합니다.

## 설정

- Vercel 환경 변수 `GROQ_API_KEY` (필수): 통화 요약에 씀
- Vercel 환경 변수 `SUMMARY_MODEL` (선택): 요약 모델, 기본값 `openai/gpt-oss-20b`

## 통화 녹음 자동 기록

1. 갤럭시 전화 앱에서 통화 자동 녹음을 켭니다.
2. 앱의 더보기 → 통화 녹음 자동 기록을 켭니다.
3. 앱을 열 때마다 새 녹음 중 파일 이름의 번호나 이름이 수첩 손님과 맞고 30초가 넘는 통화만 요약해 손님 기록에 적습니다. 손님이 아닌 통화는 폰 밖으로 보내지 않습니다.

`android-app/android/app/testkey.jks`는 시험판 전용 서명 키입니다. 플레이스토어에 올릴 때는 새 키를 따로 만들어야 합니다.
