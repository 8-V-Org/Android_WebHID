# Security Policy

## Reporting a Vulnerability
If you discover a security vulnerability in **WebHID Bridge**, please **do not** open a public issue.
Instead, report it privately via GitHub Security Advisories or email `home@8-v.org`.

## Security Boundaries
- `usesCleartextTraffic="false"` and `shouldOverrideUrlLoading` enforce `https://` origins only.
- `webhid_shim.js` refuses to initialize on non-`https:` origins.
- USB Host `BroadcastReceiver` is registered with `RECEIVER_NOT_EXPORTED` and explicit package-scoped `PendingIntent`.
- Release builds must never commit `*.jks`, `keystore.properties`, or Play service-account JSON credentials.
