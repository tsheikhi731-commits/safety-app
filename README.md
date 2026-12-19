# SafeCheck

Encrypted safety check-ins between an Android phone and a friend's iPhone.

- **Android app** (`android/`): asks "Are you OK?" every 15/30/60 minutes, even when closed. Your location is encrypted on the phone with your friend's public key (ECDH P-256 + AES-256-GCM) before it's uploaded. There's also an SOS button.
- **Server** (`supabase/functions/api`): stores only encrypted blobs and check-in times. A job runs every minute. If a check-in is 10 minutes overdue, it sends your friend a push alert and lets her download the encrypted location.
- **Friend page** (`docs/`): a Home Screen web app for iPhone (iOS 16.4+). It creates the only private key that can decrypt the location, receives alerts, and shows a map.

## Install
- Android: download `SafeCheck.apk` from the latest Release and allow "install unknown apps".
- iPhone: open the invite link in Safari, then choose Share → Add to Home Screen, then open SafeCheck from the Home Screen.

Both screens show a **safety code**. Compare it once. If the codes match, nobody (including the server) has swapped the encryption keys.

## Limits
- If your phone is off or has no signal, your friend gets the *last* location your phone uploaded (taken at the most recent prompt or check-in).
- Some Android brands (Xiaomi, Huawei, Samsung…) kill background apps aggressively. Set SafeCheck's battery use to "Unrestricted".
- This is a personal tool, not an emergency service. In danger, call 112.
