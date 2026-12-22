# NEXCHAT password recovery setup

The web and Android clients send password-recovery requests through the existing Supabase Auth endpoint. Android redirects the email link to the Render web client so the user can set a new password in the secure web recovery screen.

## Supabase Auth URL configuration

In Supabase Dashboard → Authentication → URL Configuration, add these Redirect URLs:

- `https://nexchat-web-162f.onrender.com/**`
- `https://funbro123.github.io/nexchat/**`

The web client uses its current origin and path when requesting a recovery email. Android uses:

`https://nexchat-web-162f.onrender.com/?mode=reset-password`

If the GitHub Pages project URL or Render hostname changes, update the allowlist and the Android redirect constant together.

## Email template

Keep the Supabase password-recovery email template's standard confirmation URL (the `{{ .ConfirmationURL }}` link). Do not replace it with an unverified custom URL. Supabase verifies the recovery token and redirects to the allowlisted client URL.

## CAPTCHA

If CAPTCHA protection is enabled for the Auth recovery endpoint, the clients must also supply a valid hCaptcha token. Do not enable the CAPTCHA requirement for recovery until the hCaptcha widget and token submission have been configured in the web and Android recovery flows. Never put the hCaptcha secret in either client.

## Verification checklist

1. Request recovery for an existing test account.
2. Confirm the email link returns to the NEXCHAT recovery screen.
3. Set a new password and verify the web session opens.
4. Sign out and sign in with the new password.
5. Repeat the request from Android; open the email link on the same device, set the new password, and sign in to Android.
6. Confirm an unknown email receives the same generic confirmation message to avoid account enumeration.
