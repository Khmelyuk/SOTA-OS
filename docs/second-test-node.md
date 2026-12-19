# Другий тестовий вузол — встановлення schema-v1-rc.1

> **Історична інструкція.** Нижче описано опублікований prerelease `schema-v1-rc.1`
> з коміту `c8c286b`, а не збірку `main` `6e388bb`, перевірену 18 грудня 2026 року.
> Для цієї новішої збірки див. [пакет CI та SHA-256 внутрішнього ZIP](../README.md#physical-acceptance-18-december-2026).
> Не підмінюй один ZIP іншим: назва файлу однакова.

Інструкція для **Linux, Bash і JDK 21**, ручний запуск під звичайним користувачем.
Перевірений профіль — Linux x86_64. На другому комп’ютері буде нова база та власна
синтетична ідентичність. Копіювати `node.db`, пароль або ключі першого вузла не потрібно.
Робоча схема залишається **v1**; ADR-032 має статус **Proposed**.

Оновлення 02.12.2026: Альфа повідомила про приймання другого фізичного вузла та
міжмашинний P09 через тимчасовий SSH-тунель. Див. [стан перевірки доказів](p09-cross-host-acceptance.md):
точний JSON міжмашинного запуску ще очікується. Нижче залишається інструкція
нового встановлення; на вже встановленому вузлі не повторюй її поверх чинної бази.

Це встановлення CLI та підготовка локальної ідентичності. Підключення двох машин
через P09 потребує окремого налаштування повноважень, ключів, довіри та HTTPS
(див. останній розділ). Сам факт встановлення не означає успішної синхронізації.

## 1. Посилання й вимоги

- [Сторінка релізу schema-v1-rc.1](https://github.com/Khmelyuk/SOTA-OS/releases/tag/schema-v1-rc.1).
- [Завантажити готовий ZIP — 17 071 604 байти, приблизно 16,3 MiB](https://github.com/Khmelyuk/SOTA-OS/releases/download/schema-v1-rc.1/api-0.1.0-mvp.zip).
- [Контрольні суми релізу](https://github.com/Khmelyuk/SOTA-OS/releases/download/schema-v1-rc.1/SHA256SUMS).
- [Паспорт кандидата](https://github.com/Khmelyuk/SOTA-OS/releases/download/schema-v1-rc.1/candidate.json).

Коміт бінарного релізу: `c8c286bea1bdee72149ca7ee44a4e2b89b480d2b`.
SHA-256 ZIP:

```text
73aae93971de0ee8ee041440a8144343a9b14d699eaa1eb9c69dcb6b8028dc0c
```

Потрібні `java` з JDK 21, `bash`, `curl`, `unzip`, `sha256sum`, `flock` та звичайні
Linux-утиліти. Git і Gradle для готового релізу не потрібні. Залиши щонайменше
100 MiB для початкової інсталяції; база, журнали й резервні копії потребуватимуть
додаткового місця. Потрібен доступ до GitHub для завантаження.

Для Ubuntu/Debian, якщо пакети ще не встановлені:

```bash
sudo apt update
sudo apt install openjdk-21-jdk curl unzip util-linux coreutils
```

В інших дистрибутивах установи відповідні пакети їхнім менеджером. Перевір
`java -version`. Якщо є декілька JDK, вибери JDK 21 через `JAVA_HOME` і додай
`$JAVA_HOME/bin` на початок `PATH`. Саму СОТУ запускай **без sudo**.

## 2. Установлення готового релізу

Виконай весь блок у Bash. Типовий каталог:
`$HOME/.local/share/sota-os/test-node-b/schema-v1-rc.1`.
Для іншого шляху перед блоком задай абсолютний `SOTA_NODE_DIR`.
Блок відмовиться працювати поверх наявного каталогу; він нічого там не видаляє.

```bash
(
set -euo pipefail
umask 077
SOTA_NODE_DIR="${SOTA_NODE_DIR:-$HOME/.local/share/sota-os/test-node-b/schema-v1-rc.1}"
case "$SOTA_NODE_DIR" in /*) ;; *) echo 'Потрібен абсолютний SOTA_NODE_DIR' >&2; exit 1 ;; esac
for tool in java curl unzip sha256sum flock; do command -v "$tool" >/dev/null; done
if [[ -n "${JAVA_HOME:-}" ]]; then
  JAVA_CMD="$JAVA_HOME/bin/java"
else
  JAVA_CMD="$(command -v java)"
fi
JAVA_VERSION="$("$JAVA_CMD" -version 2>&1)"
if [[ ! "$JAVA_VERSION" =~ version\ \"21[.\"] ]]; then
  echo 'Вибери JDK 21 через JAVA_HOME/PATH і повтори.' >&2
  exit 1
fi
mkdir -p -- "$(dirname -- "$SOTA_NODE_DIR")"
mkdir -m 700 -- "$SOTA_NODE_DIR"
cd -- "$SOTA_NODE_DIR"
mkdir -m 700 release data bin logs backups secrets
curl --fail --location --proto '=https' --proto-redir '=https' \
  --retry 3 --connect-timeout 20 --max-time 600 \
  --output release/api-0.1.0-mvp.zip \
  https://github.com/Khmelyuk/SOTA-OS/releases/download/schema-v1-rc.1/api-0.1.0-mvp.zip
printf '%s  %s\n' \
  73aae93971de0ee8ee041440a8144343a9b14d699eaa1eb9c69dcb6b8028dc0c \
  release/api-0.1.0-mvp.zip > release/SHA256SUMS
sha256sum -c release/SHA256SUMS
unzip -q release/api-0.1.0-mvp.zip -d release
chmod 700 release/api-0.1.0-mvp/bin/api
./release/api-0.1.0-mvp/bin/api init --db "$SOTA_NODE_DIR/data/node.db"
cat > bin/sota <<'SOTA_LAUNCHER'
#!/usr/bin/env bash
set -euo pipefail
umask 077
node_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
for argument in "$@"; do
  if [[ "$argument" == --db || "$argument" == --config ]]; then
    echo 'Цей локальний launcher прив’язаний до data/node.db; конфігурація P09 окрема.' >&2
    exit 2
  fi
done
[[ -s "$node_root/data/node.db" ]] || { echo 'База відсутня або порожня.' >&2; exit 2; }
exec flock -n "$node_root/data/cli.lock" \
  "$node_root/release/api-0.1.0-mvp/bin/api" "$@" --db "$node_root/data/node.db"
SOTA_LAUNCHER
chmod 700 bin/sota
./bin/sota help > logs/help.txt
./bin/sota init
printf 'Установлено: %s\n' "$SOTA_NODE_DIR"
)
```

Очікувано: перевірка ZIP завершується `OK`, CLI повідомляє `SOTA OS database ready`,
наприкінці виводиться каталог встановлення. Повторний `init` відкриває ту саму базу.
Якщо будь-який крок завершився помилкою, не переходь до створення ідентичності:
збережи повідомлення й частково створений каталог для діагностики. Для нової спроби
використай інший порожній шлях, не перезаписуй базу.

## 3. Власна тестова ідентичність

Відкрий інтерактивний термінал на другій машині; через SSH потрібен TTY (`ssh -t`).
Перейди в каталог встановлення (заміни шлях, якщо вибрав інший):

```bash
cd "$HOME/.local/share/sota-os/test-node-b/schema-v1-rc.1"
./bin/sota auth create --handle node-b-operator
```

Придумай **окрему тестову парольну фразу, 12–1024 символи**, введи її двічі у
прихованому запиті. Збережи її у своєму менеджері паролів; не передавай аргументом
команди, у Git чи в повідомленні з результатами встановлення.
Запиши виведений новий `Person ID`. Успішне завершення містить
`Local authentication enabled in Sota unit 'local'`.

Цю команду виконай один раз. За помилки не повторюй її наосліп: Person/Identity
можуть уже існувати, навіть якщо налаштування пароля не завершилося. Збережи
повідомлення й Person ID для розбору; це не причина видаляти базу.

Перевір автентифікацію командою читання; введи щойно створений пароль:

```bash
./bin/sota consent list --handle node-b-operator
```

На свіжій базі немає згод. Створення облікового запису **не видає Core-повноважень,
членства, права приймати peers або підписувати події**. Назва `node-b-operator`
є лише локальним логіном. Майбутній P09 `node ID` — окреме стабільне налаштування.

Не запускай `demo` в цій базі для «активації»: demo створює окремий приклад Core
зі своїм grant і не є процедурою мережевого налаштування. Для demo потрібна інша
одноразова база. Перший локальний пілот також має непідписану demo-історію;
встановлення другого вузла не перетворює її на підписані P09-факти.

## 4. Контроль після встановлення

```bash
./bin/sota init
sha256sum -c release/SHA256SUMS
stat -c '%a %n' . data data/node.db
```

Очікувано: відкриття без помилок, checksum `OK`, каталоги `700`, база `600`.
Локальний launcher використовує `flock` для одного процесу за раз; прямий запуск
`release/api-0.1.0-mvp/bin/api` цього блокування не має. Після завершення CLI
постійний процес не працює. Автозапуск, мережевий listener і firewall цей блок не змінює.

Звіт для наступного етапу: ОС/архітектура, `java -version`, абсолютний шлях,
checksum `OK`, Person ID та результат `consent list`. Паролі, бази й приватні ключі
до звіту не додавай. DNS/IP приватної мережі знадобляться при налаштуванні зв’язку.
Резервні копії роби за [процедурою зупиненого вузла](node-backup-recovery.md),
з урахуванням SQLite WAL. Не копіюй працюючу БД як один файл.

## 5. Наступний етап: з’єднання двох машин

Для встановленого релізу **немає CLI-майстра початкового P09 provisioning**.
Команди `sync serve`, `sync once` і `sync run` працюють із заздалегідь підготовленим
сховищем. Не можна обійти цю вимогу ручними SQL-вставками повноважень.

Після локального приймання обох машин потрібно підготувати:

1. Власні сталі node IDs, Person IDs та окреме підписане тестове середовище; явно
   визначити джерело й межі повноважень операторів. Це не затвердження Genesis ADR.
2. Незалежні Ed25519-ключі, дозволи peers за actor/context/origin/direction через
   `P09Runtime.peerProvisioning` / `keyProvisioning` під уповноваженим оператором.
3. Окремі TLS server keystores, взаємну перевірку сертифікатів і truststores,
   bearer tokens для кожного напрямку. DNS/IP endpoints мають відповідати SAN
   сертифікатів. Обрати конкретний інтерфейс приватної мережі та доступність порту.
4. Контрольований HTTPS-запуск, обмін підписаними тестовими фактами, розрив мережі,
   автономну роботу, повторний обмін і перевірку журналів/checkpoints без дублікатів.

Докладні контракти: [P09 HTTPS pilot](p09-https-pilot.md),
[background sync і конфігурація](p09-background-sync.md),
[відновлення](node-backup-recovery.md).
[Готова двовузлова репетиція](getting-started.md) використовує два процеси на
одній машині й тестові повноваження; її успіх не підтверджує зв’язок двох фізичних вузлів.

## Перевірка цієї інструкції

30 листопада 2026 року точний блок встановлення виконано локально в новому
тимчасовому каталозі на Linux x86_64/JDK 21. Пройшли вісім груп перевірок:
завантаження й SHA-256, init/help/reopen, інтерактивне створення логіна, читання
згод після автентифікації, schema 1/integrity/foreign keys, права 700/600,
відмова повторного встановлення без зміни БД та захист launcher від зміни БД/config.
У базі — по одному Person, Identity і local credential; нуль Core, Membership,
Authority, actor keys, peers та sync journal records. Це локальна перевірка інструкції
від 30 листопада; наступні повідомлені результати другої машини наведено в оновленні вище.
