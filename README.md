# NEXCHAT

Личный Android-мессенджер для общения и звонков.

## Технологии

- Android-приложение на Kotlin и Jetpack Compose.
- Supabase Auth для регистрации, входа и восстановления сессии.
- Supabase Database и Storage для чатов, сообщений и вложений.
- Android foreground service для фоновой проверки новых сообщений и входящих звонков.
- Локальные уведомления Android для новых сообщений и звонков.

## Фоновая работа

После успешного входа приложение запускает `NexBackgroundService`.

Служба:
- показывает постоянное уведомление «NEXCHAT активен»;
- хранит refresh token в EncryptedSharedPreferences;
- обновляет сессию через Supabase Auth;
- периодически проверяет сообщения и входящие сигналы звонков;
- показывает системные уведомления о новых событиях.

Это polling через Supabase, а не push через FCM. Поэтому доставка зависит от доступности сети, фоновой работы Android и ограничений батареи. Принудительная остановка приложения пользователем может остановить службу. Для повторного запуска откройте NEXCHAT.

## Сборка APK

GitHub Actions workflow: **Build NEXCHAT APK**.

Workflow:
1. Загружает модель распознавания русской речи.
2. Собирает debug APK.
3. Проверяет, что размер APK не превышает 360 000 000 байт.
4. Публикует APK в GitHub Release с тегом `latest`.

[Скачать последнюю сборку APK](https://github.com/FunBro123/nexchat/releases/latest/download/app-debug.apk)

[Открыть GitHub Releases](https://github.com/FunBro123/nexchat/releases)

## Секреты GitHub Actions

Для сборки и подключения Supabase используются secrets:
- `SUPABASE_URL`
- `SUPABASE_ANON_KEY`

Для настройки TURN-сервера звонков опционально:
- `NEXCHAT_TURN_URLS`
- `NEXCHAT_TURN_USERNAME`
- `NEXCHAT_TURN_CREDENTIAL`

Не добавляйте пароли, refresh tokens, приватные ключи или service-role ключ Supabase в исходный код и публичные логи.

## Ограничения фоновой доставки

NEXCHAT пока использует периодическую проверку Supabase, а не системный push-сервис. Android может ограничивать фоновые процессы в зависимости от настроек энергосбережения. Если приложение было принудительно остановлено, откройте его снова.
