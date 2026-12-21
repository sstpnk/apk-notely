# Notely

A small native Google Keep client for Android, built with Kotlin and the Android platform UI. Your notes stay in your Google account; Notely provides a lightweight interface for reading and editing them.

[Download the latest APK](https://github.com/sstpnk/apk-notely/releases/latest) · [Release notes](docs/releases/0.1.0.md) · [Русский](#русский)

## Install and use

1. Download `notely-0.1.0.apk` from [Releases](https://github.com/sstpnk/apk-notely/releases).
2. Install it on Android 6.0 or later. Allow installation from your browser or file manager if Android asks.
3. Sign in through the Google sign-in screen in the app, then load your notes. Additional accounts can be added from the profile menu.

The Keep interface is native. A WebView is used only for Google sign-in, not to display the Keep website. No Google Cloud project, manual cookies, API keys, or HAR imports are required to use the app.

Open a note to edit it. In a checklist, Enter creates a separate item. Drag the six-dot handle vertically to reorder items, right to indent, or left to return to the top level. A parent moves with its children; the editor supports one level of indentation. Use Back or **Save and close** to submit your changes.

## Features

- Google account notes, text notes and checklists, with multiple account switching.
- Full-screen editing, new notes, pinned notes, checklist nesting, and completed-item groups with parent context.
- Search, grid/list layouts, default/creation/modification sorting, archive, trash, and restore.
- Label creation, renaming, deletion, assignment, and filtering. Deleting a label keeps its notes.
- Light, dark, and system themes; a full-height navigation drawer that closes when tapped outside.
- Server settings for new/checked item placement, link previews, and sharing; local theme and default note type preferences.
- Experimental reminder handling through Google Tasks: creation, date/time changes, daily repetition, unlinking, and task deletion. Sharing invitations are also available when sharing is enabled.

Notely reads the server again after a write to check the result. If confirmation is unavailable, the editor retains the draft and offers a read-only **Check on server** action instead of automatically submitting the same write again. Drafts are held in memory and do not survive process termination.

## Status and limitations

**0.1.0 is an early release using unofficial Google Keep and Google Tasks protocols.** Google can change or block them. Protocol fixtures and unit tests do not establish live service compatibility; reminder authentication and newer mutations still need testing on a real account. See the [HAR validation report](docs/har-validation.md) for the evidence and remaining gaps.

- Deleting individual checklist items, opening attachments, and permanently deleting notes are not implemented.
- Repetition beyond daily reminders, editing an entire recurring series, and removing an entire series are not implemented. Existing series edits apply only to the selected reminder.
- Tasks changes and Keep reminder links are separate requests, so one can succeed while the other remains unconfirmed.
- The current app interface is in Russian.

The app has no separate local-only notebook. Account credentials are encrypted on the device using Android Keystore. Sign-in page caching is disabled, and temporary login data is cleared after sign-in. Android/WebView can still create service files; zero cache usage is not guaranteed. Raw HAR captures, account credentials, and signing keys are not included in the repository or release assets.

## Build

Requirements: JDK 17, Android SDK Platform 35, and Android SDK Build Tools 35.0.0. Gradle dependencies must be available locally or downloaded on the first build.

Windows PowerShell:

```powershell
.\gradlew.bat :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease --no-daemon
```

Linux/macOS:

```sh
./gradlew :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease --no-daemon
```

Output: `app/build/outputs/apk/release/notely-0.1.0.apk`.

Package: `tech.stpnk.notely`. Version: `0.1.0`, version code: `1`. The project uses native Android views without AndroidX, Compose, or Google Play Services SDK dependencies. R8 is enabled for release builds.

The current release uses the existing Android debug signing certificate for compatibility with the earlier test APKs. Local builds use the debug keystore of the build environment; another key cannot update the published APK in place. The private key is not distributed.

## Русский

Notely — лёгкий нативный клиент Google Keep для Android 6.0 и новее. Заметки хранятся в Google-аккаунте. Для первого входа используется отдельное окно Google; сам интерфейс заметок нативный. Переносить cookies, ключи или HAR на телефон не нужно.

Скачайте APK из [релизов](https://github.com/sstpnk/apk-notely/releases/latest), установите и войдите в аккаунт. В меню профиля можно добавить и переключить аккаунты. Доступны текстовые заметки и списки, редактирование, поиск, сетка и список, сортировка, архив, корзина, ярлыки и темы.

В редакторе Enter создаёт новый пункт. Перетаскивайте маркер из шести точек вверх/вниз для перестановки, вправо для вложения и влево для подъёма уровня. Для сохранения нажмите «Назад» или «Сохранить и закрыть». При неопределённом результате используйте «Проверить на сервере»; черновик остаётся в памяти до закрытия редактора или завершения процесса.

Версия 0.1.0 использует неофициальные протоколы. Напоминания и новые серверные операции пока требуют проверки на действующем аккаунте. Не реализованы удаление отдельных пунктов, просмотр вложений, удаление заметок навсегда и управление всей повторяющейся серией. Подробнее — в [отчёте проверки](docs/har-validation.md).

---

Notely is an independent project and is not affiliated with Google. Google Keep is a service of Google LLC.
