# EduPlayer — Testing Guide

## What this app does
EduPlayer plays YouTube videos inside a restricted WebView.  
- Educational videos on the home screen are converted to privacy-enhanced embed URLs before loading.  
- Any attempt to navigate away (suggestions, search, channels, Shorts, playlists, feeds) is blocked and shows an "Access Restricted" toast.  
- Long-press context menu is disabled — no "Copy URL" or "Open in browser".  
- Back button always exits the player to the home screen; it never calls `webView.goBack()`.

---

## Prerequisites

| Tool | Version |
|------|---------|
| Android Studio | Hedgehog (2023.1.1) or newer |
| Android Gradle Plugin | 8.3.0 |
| Compile / Target SDK | 34 |
| Min SDK | 21 (Android 5.0) |
| Java | 8 |

---

## Build & Install

```bash
# From the EduPlayer/ directory:
./gradlew assembleDebug

# Install directly to a connected device / emulator:
./gradlew installDebug

# Or open in Android Studio → Build → Run
```

---

## Test Sequence (follow in order)

### SETUP
- [ ] Install APK on Android phone.
- [ ] If available, repeat every test on an Android tablet.
- [ ] Have a second device or browser ready to verify URLs are correct.

---

### TEST 1 — App launches successfully
**Action:** Open EduPlayer  
**Expected:** Home screen shows 12 video cards. No search bar visible. App bar title reads "EduPlayer".

---

### TEST 2 — Educational video plays
**Action:** Tap **Solar System Educational** (item 1)  
**Expected:** Player screen opens, ProgressBar spins briefly, YouTube embed video starts playing.  
**In Logcat:** `ALLOWED — https://www.youtube-nocookie.com/embed/libKVRa01L8?...`

---

### TEST 3 — Short URL converts to embed
**Action:** Tap **Photosynthesis Explained** (item 2, `youtu.be/…` URL)  
**Expected:** Video plays correctly — short URL converted to embed before loading.

---

### TEST 4 — Mobile YouTube URL converts to embed
**Action:** Tap **Mobile YouTube URL** (item 6, `m.youtube.com/…` URL)  
**Expected:** Video plays — `m.youtube.com/watch?v=` converted to embed.

---

### TEST 5 — Direct embed URL loads unchanged
**Action:** Tap **Direct Embed URL** (item 7, already `youtube-nocookie.com/embed/…`)  
**Expected:** Video plays without redirection.

---

### TEST 6 — YouTube Shorts blocked at tap
**Action:** Tap **YouTube Shorts ← MUST BLOCK** (item 8)  
**Expected:** Player shows error view ("This content is restricted") + Toast "Access Restricted".  
No video plays, no YouTube page loads.

---

### TEST 7 — Channel page blocked at tap
**Action:** Tap **Channel Page ← MUST BLOCK** (item 9)  
**Expected:** Same as Test 6.

---

### TEST 8 — Search results blocked at tap
**Action:** Tap **Search Results ← MUST BLOCK** (item 10)  
**Expected:** Blocked immediately with toast.

---

### TEST 9 — Playlist blocked at tap
**Action:** Tap **Playlist Page ← MUST BLOCK** (item 11)  
**Expected:** Blocked immediately.

---

### TEST 10 — Trending feed blocked at tap
**Action:** Tap **Trending Feed ← MUST BLOCK** (item 12)  
**Expected:** Blocked immediately.

---

### TEST 11 — In-player navigation blocked
**Action:** Tap item 1 to open a playing video. While playing:
- Tap the YouTube logo in the top-left of the player.  
- Tap the channel name link (if visible).  
- Tap any suggested video card that appears.  
- Tap "Subscribe" button.  

**Expected:** Each tap shows "Access Restricted" toast; the player stays on the embed page or returns to home.

---

### TEST 12 — Long-press disabled
**Action:** Long-press anywhere on the player screen WebView.  
**Expected:** No context menu appears ("Copy URL", "Save link", "Open in browser" are not shown).

---

### TEST 13 — Back button exits player
**Action:** While a video is playing, press the hardware/gesture Back button.  
**Expected:** Returns to home screen immediately (no internal WebView back navigation).

---

### TEST 14 — Orientation change
**Action:** Rotate phone to landscape while video plays.  
**Expected:** Video continues playing; layout adapts. No "Access Restricted" error on rotation.

---

### TEST 15 — No internet — error shown
**Action:** Disable WiFi + mobile data, then tap a video.  
**Expected:** Error view shows "No internet connection. Please check your network and try again."

---

### TEST 16 — Clear cache from menu
**Action:** On the home screen, tap the ⋮ overflow menu → **Clear Cache**.  
**Expected:** Toast "Cache cleared". Subsequent video loads should fetch fresh content.

---

### TEST 17 — About dialog
**Action:** Tap ⋮ → **About**  
**Expected:** Dialog explains the app purpose and version. No links inside the dialog.

---

## Logcat Filters (Android Studio / adb logcat)

```
tag:UrlValidator     # Shows ALLOWED / BLOCKED for every URL checked
tag:UrlConverter     # Shows original → embed conversion
tag:RestrictedWebViewClient  # Shows page start/finish/errors
```

Quick adb command:
```bash
adb logcat -s UrlValidator:D UrlConverter:D RestrictedWebViewClient:D
```

---

## Student Bypass Attempt Checklist

| Attempt | Defence |
|---------|---------|
| Copy video URL via long-press | Long-press consumed; no context menu |
| Open in external browser from player | No "Open in browser" option anywhere |
| Use phone Back to reach YouTube history | `onBackPressed()` calls `finish()`, not `goBack()` |
| Try to sign into YouTube | `accounts.youtube.com` and `accounts.google.com` blocked |
| Tap channel name in embed | Navigation intercepted by `shouldOverrideUrlLoading` |
| Type a URL somewhere | No address bar in app |
| Inject JS via ADB | `disablekb=1` and embed sandbox limit impact; WebView debug can be disabled in release |
| Open Shorts link | `isBlockedType()` detects `/shorts/` before even loading |

---

## Tablet-specific checks

- Home screen RecyclerView cards should stretch to full width.
- Player WebView should centre the video; black bars on top/bottom are normal.
- Landscape orientation on tablet should work (video stays playing).

---

## Known Limitations

1. **`rel=0` YouTube policy change (2018):** `rel=0` now shows related videos from the *same channel* rather than completely suppressing them. There is no public parameter to disable this entirely in the embed player without YouTube Premium or IFrame API with custom playlists.
2. **YouTube branding in embed:** The YouTube logo in the top-right of the embed player is non-interactive (it does not navigate when tapped) because `shouldOverrideUrlLoading` intercepts it.
3. **Private or age-restricted videos:** Will show a YouTube error inside the WebView; the app will surface "Unable to load this video."
