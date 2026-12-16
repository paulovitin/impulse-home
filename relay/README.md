# Login relay

The small page behind the car's "connect Drive / Dropbox" QR code (`lib/relay.mjs`). The phone signs
in at Google or Dropbox; this page holds the one-time code until the car takes it. No token,
password, video or trip passes through it.

Environment: `PUBLIC_URL` (no trailing slash), `GOOGLE_CLIENT_ID`, `DROPBOX_APP_KEY`. These are public
ids; the secrets live only in the app's build. At each provider, register `PUBLIC_URL/done` as the
redirect address.

Test: `node scripts/test-login-relay.mjs`.
