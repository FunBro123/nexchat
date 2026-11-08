# Подключение Firebase к NEXCHAT

Эти файлы — заготовка безопасной конфигурации. Пока Firebase-проект не создан и Android-конфигурация не добавлена, приложение остаётся демонстрационной версией.

## 1. Создать проект
1. Открой https://console.firebase.google.com/ и войди в свой Google-аккаунт.
2. Создай проект NEXCHAT.
3. Добавь Android-приложение с package name: `ru.nexchat.app`.
4. Скачай `google-services.json` и положи его в папку `app/` локально. Не публикуй этот файл в открытых репозиториях и не присылай SMS-коды.

## 2. Включить сервисы
- Authentication → Sign-in method → Phone.
- Firestore Database.
- Storage.
- Cloud Messaging.

Ограничь разрешённые регионы SMS, настрой лимиты и используй тестовые номера Firebase во время разработки. SMS может быть платным или ограниченным по квоте.

## 3. Применить правила
Установи Firebase CLI и выполни из корня проекта:

```bash
firebase login
firebase use --add
firebase deploy --only firestore:rules,storage
```

Правила в корне проекта закрывают данные для неавторизованных пользователей и ограничивают чтение чатов их участниками. Проверь их в Firebase Rules Playground и Emulator Suite перед публикацией.

## 4. Модель данных
- `users/{uid}`: профиль владельца аккаунта.
- `chats/{chatId}`: `memberIds`, `createdBy`, метаданные.
- `chats/{chatId}/messages/{messageId}`: `senderId`, `text`, `type`, `createdAt`, необязательный `attachmentPath`.
- `chat-uploads/{chatId}/{fileName}`: вложения участников чата.

## Важно
- Никогда не добавляй service-account JSON, приватные ключи, пароли или SMS-коды в Git.
- Firebase client config не заменяет правила безопасности.
- Перед реальным запуском нужны тесты правил, антиспам/лимиты, обработка блокировок пользователей и корректная политика удаления данных.
- Настоящая сквозная шифрация здесь ещё не реализована; не называй текущую версию E2E-зашифрованной.
