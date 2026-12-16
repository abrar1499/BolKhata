# Smart Expense — waiting updates (next release)

No release until the owner says so (planned: about 1 month after 1 Dec 2026).
Every session adds its work here. Before the next release, everything below must be in the release branch.

## Ready (code done, not released)
- [ ] **Chat fixes (1.581)** — branch `ccr-cf5f0ea4-ferqxw` / `auto/chat-test`: counts with units, cancel after a save,
      done plans and wages read right.
- [ ] **Edge-to-edge for Android 15** — branch `edge-to-edge`, commit `2adb825` (only `MainActivity.kt`):
      `enableEdgeToEdge()`, no deprecated `statusBarColor` / `setDecorFitsSystemWindows`. Clears the two Play Console warnings.
- [ ] **Own Expense accounts (5 Dec 2026)** — branch `ccr-cf5f0ea4-ferqxw`, commit `5b2b54e`: a new Expense account the app
      did not have showed as "Other" in the Cashbook and was missing from the Move list. Now the Cashbook names the account
      and Move lists it (with its things).

- [ ] **Firebase + review card (16 Dec 2026)** — branch `ccr-cf5f0ea4-ferqxw`, commit `2ecc399`: `Track.kt` sends the
  Firebase Analytics event `first_entry` the first time an entry is saved; the Play build asks for Google Play's review
  card once (10 entries, 3 days). Firebase project `smart-expense-72e78` (`app/google-services.json`). After release:
  mark `first_entry` as a key event, import it into Google Ads, new App campaign bidding on it.

## Must be carried into the release branch (already on `main`, a release would erase them)
- [ ] Website: `docs/index.html`, `docs/sitemap.xml`, `docs/site/` (whole folder), `docs/delete-data.html`,
      `docs/privacy.html` (15 Dec 2026: delete-data page added; privacy says voice goes to Groq only with the person's own key).
      Play Data safety links to `delete-data.html` — never delete it.
- [ ] Google Search Console file: `docs/googlea83187453444988e.html` — never delete it
- [ ] This file: `UPDATES.md`

## To fix before release
- [ ] Chat reads "Bilal Khan ko 300 udhaar diye" as an expense "Bill khana" (Food) instead of a loan to Bilal Khan.
- [ ] "Nargis Salim se 200 liye" was saved as Gifts & Charity instead of money taken from Nargis Salim.
- [ ] Owner's own voice change, not committed, in the old local checkout `C:\Users\ibrar\BolKhata`
      (mic source `MIC` instead of `VOICE_COMMUNICATION`; shorter silence wait). Ask the owner before including it.

## Ideas (not started)
- [ ] Ask "already saved?" when the same amount is saved under another name on the same day.

## Play Console, at release time
- [ ] New "What's new" text (the live one is old).
- [ ] Check the Data safety form matches what the app and its ads SDK really collect and share (now also Firebase
  Analytics: App interactions, Device IDs, purpose Analytics).

## Done (no release needed)
- Store listing: new screenshots (5, English, white), "No ads" removed, name "Smart Expense: Khata Cashbook",
  Urdu / Hindi / Arabic listings.
- Website live at https://abrar1499.github.io/BolKhata/ and verified in Google Search Console; sitemap submitted.
- AdMob app linked to the Play listing.
