# ErItemClear 2.0 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Выпустить проверяемую версию 2.0 с сохраняемым состоянием и безопасным управлением дропом.

**Architecture:** ItemTracker владеет состоянием предметов и PDC-сроками; события и команды работают через его интерфейс. Settings атомарно меняет валидный снимок настроек. HTTP изолирован от Bukkit и отменяется при завершении.

**Tech Stack:** Java 21, Paper API 1.21.1, Gradle 8.14.3, JUnit 5, MockBukkit, Mockito.

**Spec:** `docs/superpowers/specs/2026-12-03-eritemclear-2-design.md`

## Global Constraints

- Paper/Purpur 1.21.x, Java 21; обычный plugin.yml и старые имена/команды.
- Все операции с сущностями в главном потоке; HTTP вне него.
- Срок по реальному времени сохраняется в PDC сущности; остановка не удаляет дроп.
- Старые настройки, резервная копия миграции, атомарный reload.
- Без Folia, GUI, NMS, БД и обязательных runtime-зависимостей.

## Review Focus

- Повторное обнаружение и поздние callbacks не продлевают срок и не воскрешают удалённые записи.
- Незагруженные чанки не загружаются обходом и не удерживаются ссылками трекера.
- Частичный pickup/merge сохраняет остаток, отменённые события не меняют состояние.
- Ошибка косметического эффекта не блокирует удаление и не теряет работу.
- Ошибка YAML/записи/HTTP не оставляет частично применённое состояние или незавершённые фоновые потоки.

### Task 1: Конфигурация и миграция

**Files:** `config/Settings.java`, новый `config/ConfigurationException.java`, `config/SettingsTest.java`, `config/MigrationTest.java`.

**Interfaces:** сохранить существующие getters Settings и `load()`; добавить `getHologramsEnabled(): boolean`, `getMaxHolograms(): int`, `getBatchSize(): int`, `getScanChunksPerTick(): int`, `getExcludedWorlds(): Set<String>`, `isUpdateCheckEnabled(): boolean`, `message(String): String`. `ConfigurationException` — отказ загрузки с путём ошибочного ключа. Загрузка реального файла через YamlConfiguration; тестовая загрузка через `load(ConfigurationSection)` без диска. Дисковую миграцию выполняет `ConfigurationMigration.migrate(Path, YamlConfiguration)`.

- [x] Написать тесты defaults/legacy, нормализации, неправильных типов, namespace:key, атомарного отказа (`default-time` остаётся 60 после попытки загрузить -1), резервной копии и сохранения неизвестного ключа.
- [x] Запустить новые тесты, сохранить красный результат.
- [x] Реализовать неизменяемый снимок, валидацию и резервное атомарное сохранение config-version 2.
- [x] Проверить профильные тесты, сделать локальный коммит (`bcadf40` в изолированном worktree; код включён в общую интеграцию).

### Task 2: Учёт, отображение и события

**Files:** `item/ItemTracker.java`, `data/TrackedItem.java`, `item/Hologram.java`, `item/Filter.java`, `item/Lifetime.java`, `task/Cleaner.java`, `listener/ItemEvents.java`, тесты tracker/events.

**Interfaces:** `ItemTracker(JavaPlugin, Settings, Clock)`; тестовый конструктор принимает Hologram и Effects. Операции `track(Item)`, `reconcile(Item)`, `merge(Item, Item)`, `tick()`, `unload(Item)`, `reload()`, `close()`, `snapshot(): List<TrackedItem>`. TrackedItem содержит Item, необязательный display и expiresAt; без ссылки на Chunk. `Cleaner` вызывает tick, события передают факты трекеру.

- [x] До переписывания воспроизвести отменённые события обычными регрессионными тестами, а не только диагностическими пробами.
- [x] Тестами закрепить Clock 0→2000, повтор track, восстановление PDC, shutdown/unload без удаления Item, повторный вход, удаление/добавление записей из события и сбои отображения/эффектов.
- [x] Реализовать очередь ограниченных порций UUID и проверку идентичности записи. Ошибки сохраняют незавершённую работу, журнал ограничен по частоте.
- [x] Реализовать MONITOR/ignoreCancelled, объединяемую очередь отложенной сверки, earliest deadline при merge, частичный pickup, лимит голограмм и восстановление.
- [x] Прогнать профильные тесты и сохранить эквивалент всех прежних регрессий; общая интеграция закоммичена в `292702c`.

### Task 3: Проверка обновлений

**Files:** `update/GithubApi.java`, `update/Version.java`, `service/UpdateAlert.java`, HTTP/version tests.

**Interfaces:** GithubApi реализует AutoCloseable и `getLatestVersion(Consumer<String>)`, использует внедряемые URI/transport/scheduler в тестах; production — Java HttpClient и main-thread delivery. Ошибка передаётся однократно, одновременные запросы объединяются. UpdateAlert имеет `check()`, `notifyIfAvailable(Player)`, `close()` и доступное состояние для status.

- [x] Воспроизвести двойной callback до правки; тесты 200/malformed/404/429/500, восстановление, повтор, отмена, shutdown, semver 2.0.0 против 1.9.9 и dev.
- [x] Реализовать таймауты, лимит ответа, максимум 2 повтора, отмену и защиту от поздних доставок.
- [x] Вынести работу с Bukkit на главный поток, исключить повторный callback при исключении потребителя; профильные тесты и коммит (`0fcb8b9` в изолированном worktree; код включён в общую интеграцию).

### Task 4: Команды и запуск

**Files:** `command/Commands.java`, `BetterItemClear.java`, `src/main/resources/{plugin,config}.yml`, новые `task/LoadedChunkScanner.java`, `command/ClearOperation.java`, tests.

**Interfaces:** Commands принимает ItemTracker/Settings и использует snapshots. ClearOperation хранит снимок UUID, `step(int)`, `cancel()`, счётчики прогресса; повторный start возвращает текущую операцию. Сканер держит координаты загруженных чанков, проверяет loaded перед доступом, выдаёт `scan-chunks-per-tick` порций.

- [x] Тесты прав, tab completion, info: 2 стака размером 3 и 7 → 2 entities/10 items; clear по миру, повтор и cancel, отключённые holograms.
- [x] Реализовать help/reload/info/clear/cancel/status, русский текст, permissions и предложения миров.
- [x] Подключить единый task, сканер, восстановление и безопасный shutdown; тесты первого запуска/повторного reload/disable.
- [x] Проверить связанные тесты; общая интеграция закоммичена в `292702c`.

### Task 5: Воспроизводимая сборка и поставка

**Files:** `build.gradle`, Gradle Wrapper, `.gitignore`, `.github/workflows/build.yml`, README, CHANGELOG, `diagnostics/MODERNIZATION.md`.

- [x] Восстановить wrapper JAR, Gradle 8.14.3 и официальный checksum `bd71102213493060956ec229d946beee57158dbd89d0e62b91bca0fa2c5f3531`; version 2.0.0, toolchain/release 21.
- [x] Удалить только отслеживание `.gradle` в Git, сохранить локальные данные. Настроить Actions Java21/Wrapper/artifact без внешней публикации.
- [x] Перенести подтверждённые диагностические баги в обычный зелёный набор; исторический отчёт остаётся историческим.
- [x] Запустить `JAVA_HOME=/usr/lib/jvm/java-21-openjdk ./gradlew clean test build`, проверить JAR/resources и отсутствие skipped/failures; сохранить фактические логи.
- [x] Обновить документацию миграции, семантики времени, ограничений и проверки; провести независимый review всей ветки, исправить подтверждённые замечания и повторить затронутые проверки. Итог: 242 теста, 0 ошибок/пропусков; повторное независимое ревью без новых замечаний, см. `diagnostics/MODERNIZATION.md`.

Рабочие значения по умолчанию: batch-size 256, scan-chunks-per-tick 4, holograms.max-active 1000, update-check.enabled true. Максимальный срок — 604800 секунд; лимиты положительные и ограничены сверху. Реальная задержка очистки под большой нагрузкой зависит от очереди и явно описывается в README.
