# NEXCHAT: переход на Supabase

Выбранный вариант: Android APK + Supabase Auth (SMS OTP) + Postgres + Realtime + Storage.

## Что уже подготовлено
- SQL-схема профилей, личных/групповых чатов, участников и сообщений: `supabase/migrations/0001_nexchat_schema.sql`.
- Включён Row Level Security (RLS) для пользовательских таблиц.
- Правила ограничивают чтение чатов и сообщений участниками.
- Номер телефона остаётся основным идентификатором входа.

## Что должен сделать владелец проекта
1. Создать проект в Supabase Dashboard.
2. В SQL Editor выполнить весь файл `supabase/migrations/0001_nexchat_schema.sql`.
3. В Authentication → Providers включить Phone.
4. Настроить SMS-провайдера в настройках Auth. Supabase поддерживает интеграции с MessageBird, Twilio и Vonage; доступность, стоимость и доставка зависят от страны и аккаунта провайдера.
5. В Authentication настроить ограничения частоты отправки OTP и CAPTCHA/защиту от злоупотреблений.
6. В Project Settings → API получить Project URL и publishable key. В Android можно использовать только publishable/anon key вместе с RLS. Никогда не помещать secret/service_role key в APK или Git.
7. Секреты для сборки добавлять только в GitHub Actions Secrets, если они понадобятся для конфигурации сборки. Не присылать SMS-коды и приватные ключи в чат.

## Android SDK
Официальный Supabase Kotlin quickstart: https://supabase.com/docs/guides/getting-started/quickstarts/kotlin
Kotlin SDK reference: https://supabase.com/docs/reference/kotlin/installing
Phone OTP guide: https://supabase.com/docs/guides/auth/phone-login

Supabase Kotlin SDK является community-maintained. Перед добавлением зависимостей сверяйте версии BOM, Kotlin и Ktor с актуальной документацией.

## Важные ограничения текущей версии
Экран входа и локальный макет чата в APK пока не подключены к Supabase. SMS не отправляются, а сообщения не синхронизируются. SQL — подготовленная основа, не развернутый сервер. После создания Supabase-проекта потребуется подключить SDK в Android-коде, настроить SMS-провайдера, Storage bucket и Realtime, затем проверить RLS на тестовых аккаунтах.
