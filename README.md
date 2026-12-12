# Chime

Chime is an Android messaging app built with Kotlin and Jetpack Compose, backed by a Spring Boot server. It supports private conversations, group chats, voice messages, and file sharing.

The app is still under development. The focus is on getting everyday messaging right: reconnecting reliably, keeping saved chats available, and making attachments easy to send and open.

[Website](https://vishaltripathi1.github.io/Chime/) · [Privacy policy](https://vishaltripathi1.github.io/Chime/privacy.html) · [Terms](https://vishaltripathi1.github.io/Chime/terms.html)

The public pages live in `website/` and deploy to GitHub Pages when changed on `main`. They are hosted separately from the messaging backend.

## What it does

- Private and group messaging over WebSockets, with REST APIs for history and account actions.
- Delivery and read receipts, typing indicators, online status, reactions, and message editing.
- Chat search, pinning, archiving, blocking, and message deletion.
- Group settings for names, descriptions, members, and admins. Admins can remove a group from their own list or delete it for everyone.
- Photos, videos, voice recordings, PDFs, text files, and Excel attachments (`.xls`, `.xlsx`, `.csv`). Uploads are limited to 10 MB. Documents open through a compatible app on the device.
- Saved conversations through Room, with synchronization after reconnecting and older history loaded on scroll.
- Firebase push notifications, profile pictures, and light and dark themes.

Voice and video calls, biometric locking, and end-to-end encryption are not implemented. Email password recovery requires the Gmail setup below.

## How it fits together

| Part | Stack | Role |
| --- | --- | --- |
| Android app | Kotlin, Compose, Hilt, Room, Retrofit, OkHttp | UI, local messages, networking, notifications |
| Backend | Java 17, Spring Boot 3.1, Spring Security, JPA | Authentication, messaging, group permissions, file access |
| Database | PostgreSQL | Accounts, conversations, messages, and attachment records |
| File storage | Supabase Storage | Attachment bytes |
| Push notifications | Firebase Cloud Messaging | Notifications when the app is in the background |

The hosted setup uses Render for the backend and Neon for PostgreSQL. Supabase stores files; it does not replace Neon or handle Chime login. Authentication uses the backend's own access and refresh tokens.

```text
messaging-android/   Android app and unit tests
messaging-backend/   Spring Boot server, tests, and Dockerfile
.github/workflows/  Scheduled backend health check
docker-compose.yml Local PostgreSQL service
```

## Run locally

Use JDK 17, Maven, and Android Studio with Android SDK 34. The app supports Android 7.0 (API 24) and newer. Docker is only needed for the PostgreSQL option below.

Run commands from the repository root unless noted otherwise.

### Backend

For a quick local start, the `dev` profile uses a file-backed H2 database and disables Firebase push by default:

```sh
cd messaging-backend
mvn spring-boot:run -Dspring-boot.run.profiles=dev
```

To use PostgreSQL instead, start the included container from the repository root:

```sh
docker compose up -d postgres
cd messaging-backend
SPRING_DATASOURCE_PASSWORD=postgres123 FIREBASE_ENABLED=false mvn spring-boot:run
```

`postgres123` is the Compose file's local default, not a deployment password. If you override the container's credentials, set the matching `SPRING_DATASOURCE_*` variables for the backend.

The REST API runs at `http://localhost:8080/api`. Check startup with:

```sh
curl http://localhost:8080/api/v1/health
```

The WebSocket endpoint is `/api/ws`. Application routes are defined in [the controllers](messaging-backend/src/main/java/com/messaging/presentation/controller).

### Android

Open `messaging-android` in Android Studio and set its Gradle JDK to 17.

Register an Android app with package name `com.messaging` in your Firebase project. Put its `google-services.json` in `messaging-android/app/`. Use a device or emulator with Google Play services to test push notifications.

The checked-in [network constants](messaging-android/app/src/main/java/com/messaging/util/Constants.kt) point to the hosted backend. To use a local server from the Android emulator, change all three values:

```kotlin
const val BASE_URL = "http://10.0.2.2:8080/api/"
const val WS_BASE_URL = "ws://10.0.2.2:8080/api/ws"
const val ATTACHMENT_BASE_URL = "http://10.0.2.2:8080/api"
```

For a physical phone, use your computer's reachable LAN address instead of `10.0.2.2`. Use HTTPS and WSS for a hosted server.

Build a debug APK:

```sh
cd messaging-android
./gradlew :app:assembleDebug
```

The APK is written to `messaging-android/app/build/outputs/apk/debug/app-debug.apk`.

## Backend configuration

Set deployment values in the host's environment settings. Keep server credentials out of the repository and the Android app.

| Variable | Purpose |
| --- | --- |
| `SPRING_DATASOURCE_URL` | PostgreSQL JDBC URL, including the provider's SSL settings |
| `SPRING_DATASOURCE_USERNAME` | Database user |
| `SPRING_DATASOURCE_PASSWORD` | Database password |
| `JWT_SECRET` | A strong signing secret; replace the development default |
| `FIREBASE_ENABLED` | Set to `false` to run without push notifications |
| `FIREBASE_SERVICE_ACCOUNT_JSON` | Firebase service-account JSON for server-side push |
| `SUPABASE_URL` | Supabase project URL, not its dashboard URL |
| `SUPABASE_SERVICE_ROLE_KEY` | Server-side service-role key used by the storage adapter |
| `SUPABASE_STORAGE_BUCKET` | Attachment bucket name; defaults to `chime-attachments` |
| `PORT` | HTTP port; defaults to `8080` |

Firebase credentials on the server must belong to the same project as the Android configuration. The server also supports `GOOGLE_APPLICATION_CREDENTIALS` pointing to a credentials file. With push enabled, missing or invalid credentials prevent startup.

The [backend Dockerfile](messaging-backend/Dockerfile) builds the server and runs it with a bounded JVM heap. Use `messaging-backend` as the Docker build context. Database schema updates currently use Hibernate's `ddl-auto=update`; review schema changes and back up the database before deploying them.

### Password recovery email

The login screen's **Forgot password?** flow sends an eight-digit code through the Gmail HTTPS API. Codes expire after ten minutes, can be used once, and allow five attempts. Requests are limited to three per account per hour, with a sixty-second cooldown and a global thirty-requests-per-hour budget per server process. Account limits are stored in PostgreSQL; the global budget resets when the server restarts.

Configure these backend environment variables:

| Variable | Value |
| --- | --- |
| `GMAIL_SENDER` | The authorized sender account, currently `chime.app.in@gmail.com` |
| `GMAIL_CLIENT_ID` | Google OAuth client ID |
| `GMAIL_CLIENT_SECRET` | OAuth client secret |
| `GMAIL_REFRESH_TOKEN` | Offline authorization for that sender, with only the `gmail.send` scope |

Enable Gmail API in a Google Cloud project and authorize the sender using an OAuth client you control. Keep the client secret and refresh token in the server environment. Do not put them in the APK or repository. Google OAuth Playground can be used with your own client credentials for the initial authorization; its callback URL is `https://developers.google.com/oauthplayground`.

Check the OAuth app's publishing/audience settings before relying on it: external apps in Testing normally receive refresh tokens that expire after seven days for Gmail scopes. Use Google's supported personal-use or production configuration for a lasting setup. Keep billing disabled for this project's no-paid-services requirement, and stay within the provider's no-charge sending limits.

Without the OAuth credentials, recovery returns an explicit unavailable response. With credentials configured, it gives the same response for registered and unknown emails. A successful reset revokes stored sessions and closes the current WebSocket. Email delivery and a full reset still need verification against the configured Google account after deployment.

### Attachment storage and privacy

Create a **private** Supabase bucket named `chime-attachments` and configure the three storage variables above. If you restrict allowed MIME types in the bucket, include every file type you intend to send, including Excel. The bucket's size limit must also accommodate the app's uploads.

Without Supabase configuration, uploads are saved to `volume/uploads` relative to the server's working directory. This is useful locally, but files on a temporary hosting disk can disappear after a restart or deployment. Message records alone cannot recover those files.

Chime serves attachments through authenticated backend routes. Downloads require conversation access, and uploads are associated with their sender. Profile pictures are available to signed-in users. Update the backend and APK together: older clients that omit authentication on downloads will be rejected.

This is **not end-to-end encryption**. Server and Supabase project administrators can access stored files. A signed URL generated in the Supabase dashboard grants temporary access to anyone holding the complete link, including in an incognito window. Keep the bucket private so public storage URLs cannot bypass Chime's access checks.

### Hosting limits

The project can be configured with free hosting tiers, but availability and storage are still subject to provider limits. The [keep-warm workflow](.github/workflows/keep-warm.yml) calls the health endpoint periodically. Scheduled pings are not a guarantee of continuous uptime; delays, restarts, and cold starts still need to be handled by the app.

## Checks

Backend tests:

```sh
mvn -f messaging-backend/pom.xml test
```

Android unit tests and debug build:

```sh
cd messaging-android
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Before deploying messaging or attachment changes, also test with two accounts on devices: send and receive messages, reconnect after losing connectivity, and upload, open, and save an attachment. Unit tests do not verify the live Firebase, Render, or Supabase configuration.

For a bug report, include the steps, app version or commit, and exact error. Do not include passwords, access tokens, service keys, or signed attachment URLs.
