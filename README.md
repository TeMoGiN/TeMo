# Temo Downloader

تطبيق أندرويد مفتوح المصدر لتحميل الفيديو والصوت من أي رابط — بلا إعلانات، بلا تتبّع، وبلا حساب.

> **English summary below** — Temo Downloader is a free, open-source Android video/audio downloader for any link (YouTube, Facebook, X, TikTok, Instagram, Dailymotion, Vimeo, Twitch, Reddit and 1000+ sites via yt-dlp) with quality selection, audio-only downloads and clip downloads. No ads, no analytics, no account. See [English](#english-summary) below.

## المميزات

- **تحميل من أي رابط** — يوتيوب، فيسبوك، إكس، تيك توك، إنستغرام، دايلي موشن، فيميو، تويتش، ريديت… وأكتر من 1000 موقع بيدعمها yt-dlp. الصق الرابط وهيتم جلب كل الجودات المتاحة.
- **اختيار الجودة** — كل جودات الفيديو المتاحة (1080p، 720p، 480p…) + خيار "أفضل جودة".
- **صوت فقط** — حمّل الصوت بس بصيغة MP3 أو M4A.
- **تحميل مقطع** — حدد وقت البداية والنهاية (مثال: `1:30` إلى `2:45`) وحمّل الجزء ده بس، فيديو أو صوت.
- **تقدّم التحميل** — شريط تقدّم + إشعار أثناء التحميل، والتحميل بيكمل حتى لو خرجت من التطبيق.
- **سجل التنزيلات** — كل الملفات المحمّلة في مكان واحد، مع فتح ومشاركة.
- **استقبال الروابط** — شارك أي رابط فيديو أو صوت من أي تطبيق إلى Temo Downloader وهيبدأ فورًا.
- **تحديث المحرك** — زر "تحديث yt-dlp" يحدّث محرك التحميل لآخر إصدار من غير تحديث التطبيق.

## الخصوصية

- **لا إعلانات ولا تتبّع ولا تحليلات.**
- كل الشغل بيتم **على جهازك**: التطبيق بيستخدم محرك yt-dlp مدمج في التطبيق نفسه، ومفيش أي بيانات بتتبعت لأي سيرفر خاص بينا (مفيش سيرفر أصلًا).
- التطبيق بيحتاج إنترنت عشان يجلب معلومات الفيديو ويحمّله — ده اتصال مباشر بين جهازك وموقع الفيديو.
- الملفات بتتحفظ في مجلد التنزيلات على جهازك: `Downloads/Temo`.

## الاستخدام الشخصي

التطبيق للاستخدام الشخصي: حمّل الفيديوهات اللي ليك حق فيها أو المسموح تحميلها (فيديوهاتك الخاصة، أو محتوى مرخّص للتحميل). احترام حقوق النشر مسؤوليتك.

## التثبيت (من GitHub Releases)

1. افتح صفحة [Releases](https://github.com/TeMoGiN/temo/releases) من موبايلك.
2. حمّل أحدث ملف `app-debug.apk` (أو `Temo-vX.Y.Z.apk`).
3. افتح الملف وثبّته — هيطلب منك السماح بالتثبيت من مصادر غير معروفة (عادي، لأن التطبيق مش على Play Store).
4. أول تشغيل بيجهّز محرك التحميل (ثواني معدودة)، وبعدها الصق أي رابط وحمّل.

> ملاحظة: نسخة الـ APK اللي بتتبنى تلقائيًا من GitHub Actions بتكون نسخة debug موقّعة بمفتاح debug العام — آمنة للتثبيت، والكود كله مفتوح ومراجعته متاحة هنا.

## البناء من المصدر

```bash
git clone https://github.com/TeMoGiN/temo.git
cd temo
./gradlew assembleDebug
# الـ APK هيكون في: app/build/outputs/apk/debug/app-debug.apk
```

المتطلبات: JDK 17 + Android SDK (API 34) — نفس الإعداد المستخدم في GitHub Actions (شوف `.github/workflows/build-apk.yml`).

## التقنية

- **اللغة:** Kotlin — **الواجهة:** عربي (RTL) بثيم داكن — **أقل إصدار أندرويد:** 7.0 (API 24)
- **محرك التحميل:** [ytdlp-android](https://github.com/yausername/youtubedl-android) إصدار `0.18.1` (مكتبة `io.github.junkfood02.youtubedl-android`) — بيشغّل yt-dlp على الجهاز نفسه (بايثون + yt-dlp مدمجين في التطبيق)، مع FFmpeg للدمج وقص المقاطع واستخراج الصوت. وبما إن المحرك هو yt-dlp نفسه، التطبيق بيشتغل مع أي موقع بيدعمه yt-dlp (أكتر من 1000 موقع) من غير أي كود خاص بكل موقع.
- **التحميل:** Foreground Service مع إشعار تقدّم، والحفظ في `Downloads/Temo`.
- **المقاطع:** بخيار yt-dlp الرسمي `--download-sections "*start-end"` مع `--force-keyframes-at-cuts`.

## الرخصة

هذا المشروع مرخّص تحت **GPL-3.0** (شوف ملف `LICENSE`) — نفس رخصة مكتبة ytdlp-android اللي بيعتمد عليها.

## شكر

- [yt-dlp](https://github.com/yt-dlp/yt-dlp) ومطوّريه
- [ytdlp-android](https://github.com/yausername/youtubedl-android) — yausername وJunkFood02

---

## English summary

**Temo Downloader** is a free and open-source Android app to download video and audio from any link — YouTube, Facebook, X (Twitter), TikTok, Instagram, Dailymotion, Vimeo, Twitch, Reddit and 1000+ sites supported by yt-dlp.

Features: paste a video URL and pick from all available qualities, audio-only downloads (MP3/M4A), clip downloads (choose start/end times), download progress via a foreground service with notification, download history with open/share, and share-to-app from other apps. Arabic RTL UI, dark theme, no ads, no analytics, no tracking, no account.

Everything runs on-device using the bundled yt-dlp engine ([ytdlp-android](https://github.com/yausername/youtubedl-android) `0.18.1`, with FFmpeg for merging, clipping and audio extraction). Files are saved to `Downloads/Temo`. Downloads are for your own personal use — respect copyright.

Install the APK from [Releases](https://github.com/TeMoGiN/temo/releases), or build from source with `./gradlew assembleDebug` (JDK 17 + Android SDK API 34). License: GPL-3.0.
