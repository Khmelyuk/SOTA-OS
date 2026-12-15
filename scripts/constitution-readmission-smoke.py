"""Exercise local CLI exit and readmission on a newly created synthetic DB only."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shlex
import subprocess
import os
import runpy
import sqlite3
import tempfile


def grant_fixture(db, key, core, grantee, context, actions, resources):
    with sqlite3.connect(db) as conn:
        conn.execute("PRAGMA foreign_keys=ON")
        conn.execute("""INSERT INTO authority (authority_id, issuer_kind, issuer_id, subject_kind,
                     subject_id, scope_json, context_json, basis_json, valid_from,
                     accountable_kind, accountable_id, state)
                     VALUES (?, 'CORE', ?, 'PERSON', ?, ?, ?, ?, ?, 'CORE', ?, 'ACTIVE')""",
                     (key, core, grantee, json.dumps(dict(actions=actions, resources=resources, description="")),
                      json.dumps(dict(domain=context, description="")),
                      json.dumps(dict(trust=[], competence=[], note="Synthetic fixture only")),
                      "2000-01-01T00:00:00Z", core))


def provision_readmission(launcher, folder):
    fixture = runpy.run_path(str(Path(__file__).with_name("constitution-pilot-smoke.py")))
    _, read, subject, core, representative, _, auth, rep_auth = fixture["provision"](launcher, folder)
    context = "participation-pilot"
    db = folder / "pilot.sqlite"
    grant_fixture(db, "local-inviter", core, representative, context, ["membership.invite"],
                  ["core:" + core, "membership-unit:local", "person:" + subject])
    grant_fixture(db, "local-withdrawer", core, representative, context, ["membership.invitation.withdraw"],
                  ["core:" + core, "membership-unit:local", "person:" + subject])
    grant_fixture(db, "old-member-grant", core, subject, context, ["review-fixture"], ["core:" + core])
    wrapper = write_wrapper(folder, launcher)
    return fixture["terminal"], wrapper, read, subject, core, representative, auth, rep_auth


def write_wrapper(folder, launcher):
    wrapper = folder / "sota"
    wrapper.write_text("""#!/bin/sh
set -eu
umask 077
here="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
cd -- "$here"
fail() { printf '%s\\n' "$1" >&2; exit 2; }
[ -f pilot.sqlite ] && [ ! -L pilot.sqlite ] && [ -s pilot.sqlite ] ||
  fail 'Немає окремої тестової бази.'
case "${1-}:${2-}" in
  help:|consent:grant|consent:list|consent:revoke|exit:leave|exit:status|exit:obligations|exit:archive|exit:verify|admission:invite|admission:review|admission:accept|admission:withdraw) ;;
  *) fail 'Ця команда не належить до локальної репетиції.' ;;
esac
flag=
for arg do
  if [ -n "$flag" ]; then
    case "$arg" in ''|-*) fail 'Некоректне значення параметра.' ;; esac
    case "$flag" in
      --out|--file)
        case "$arg" in .*|*/*) fail 'Вкажи просте ім’я файла в папці стенда.' ;; esac
        [ ! -L "$arg" ] || fail 'Посилання на файл не дозволено.'
        ;;
    esac
    flag=
  else
    case "$arg" in
      --handle|--core|--out|--file|--id|--recipient|--purpose|--context|--action|--authority|--person|--role|--mode) flag="$arg" ;;
      -*) fail 'Цей параметр не дозволено в локальній репетиції.' ;;
    esac
  fi
done
[ -z "$flag" ] || fail 'Бракує значення параметра.'
""" + f'exec {shlex.quote(str(launcher))} "$@" --db "$here/pilot.sqlite"\n', encoding="utf-8")
    wrapper.chmod(0o700)
    return wrapper


def test_readmission(launcher, folder):
    terminal, wrapper, read, subject, core, representative, auth, rep_auth = provision_readmission(launcher, folder)
    context = "participation-pilot"

    def run(*args, replies=(), ok=True):
        output = terminal([str(wrapper), *args], replies, ok, os.environ.copy())
        assert auth[0][1] not in output and rep_auth[0][1] not in output, "Test password was echoed"
        return output

    for args in (
        ("exit", "status", "--db", "/tmp/other.sqlite"),
        ("exit", "leave", "--out", "../outside.json"),
        ("exit", "verify", "--file", "/tmp/outside.json"),
        ("exit", "verify", "--file", "alias.json"),
        ("exit", "leave", "--signing-keystore", "pilot.sqlite"),
        ("auth", "enroll"),
    ):
        link = folder / "alias.json"
        if not link.is_symlink():
            link.symlink_to("pilot.sqlite")
        result = subprocess.run([str(wrapper), *args], capture_output=True, text=True, timeout=10)
        assert result.returncode == 2 and not result.stdout and result.stderr
    assert read("select count(*) from exit_process") == [(0,)]
    print("PASS rehearsal launcher blocks another DB, outside/symlink files, and non-pilot operations")
    members = "select state from membership where person_id=? and collective_id=? order by start_at"
    grants = "select authority_id,state from authority order by authority_id"
    assert read(members, (subject, core)) == [("ACTIVE",)]

    archive = folder / "exit.json"
    run("exit", "leave", "--handle", "cli-founder", "--core", core, "--out", archive.name,
        replies=auth + [("> ", "ВИХОДЖУ З CORE " + core)])
    exit_id, stage = read("select exit_id,stage from exit_process")[0]
    assert stage == "COMPLETED" and read(members, (subject, core)) == [("REVOKED",)]
    digest = hashlib.sha256(archive.read_bytes()).hexdigest()
    assert ("old-member-grant", "REVOKED") in read(grants)
    print("PASS original CLI exit revoked membership and Core authority")

    common = ("--mode", "local-pilot", "--context", context, "--handle")
    invite = ("admission", "invite", *common, "pilot-reader", "--core", core, "--person", subject,
              "--purpose", "Synthetic return to the Core", "--role", "reviewer", "--authority")
    issue = [("> ", "НАДСИЛАЮ ЗАПРОШЕННЯ " + subject)] + rep_auth
    run(*invite, "missing-mandate", replies=issue, ok=False)
    assert read("select count(*) from event where type='MEMBERSHIP_INVITED'") == [(0,)]
    assert read(members, (subject, core)) == [("REVOKED",)]
    print("PASS no invitation or membership without an authorized representative")

    proposed = run(*invite, "local-inviter", replies=issue)
    invitation = re.search(r"Запрошення записано: (\S+)", proposed)[1]
    assert "Членство не активовано" in proposed
    assert read(members, (subject, core)) == [("REVOKED",), ("PROPOSED",)]
    print("PASS a fresh invitation is pending, not membership")

    preview = ("admission", "review", *common, "cli-founder", "--id", invitation)
    snapshot = (read(members, (subject, core)), read(grants), read("select count(*) from event"))
    for _ in range(2):
        reviewed = run(*preview, replies=auth)
        assert all(part in reviewed for part in (subject, core, representative, "reviewer", "Synthetic return to the Core"))
        assert "Перегляд не змінює членство." in reviewed and "Повторна парольна фраза" not in reviewed
    hidden_review = run("admission", "review", *common, "pilot-reader", "--id", invitation, replies=rep_auth, ok=False)
    assert "УМОВИ ВСТУПУ" not in hidden_review and "Synthetic return to the Core" not in hidden_review
    assert snapshot == (read(members, (subject, core)), read(grants), read("select count(*) from event"))
    print("PASS authenticated repeatable invitation review leaves the membership, mandate and audit unchanged")

    accept = ("admission", "accept", *common, "cli-founder", "--id", invitation)
    hidden = run("admission", "accept", *common, "pilot-reader", "--id", invitation,
                 replies=rep_auth, ok=False)
    assert "УМОВИ ВСТУПУ" not in hidden and "Synthetic return to the Core" not in hidden
    declined = run(*accept, replies=auth + [("> ", "НЕ ПРИЙМАЮ")], ok=False)
    assert "Ви не прийняли запрошення. Членство не змінено." in declined
    assert "Повторна парольна фраза" not in declined
    assert all(item in declined for item in (subject, core, representative, "reviewer", "Synthetic return to the Core"))
    assert read(members, (subject, core)) == [("REVOKED",), ("PROPOSED",)]
    assert read("select count(*) from event where type='MEMBERSHIP_ACCEPTED'") == [(0,)]
    print("PASS only the invitee sees terms; declining them has no membership effect")

    def withdraw(code, handle="pilot-reader", authority="local-withdrawer", proof=rep_auth, ok=True):
        return run("admission", "withdraw", *common, handle, "--id", code, "--authority", authority,
                   replies=[("> ", "ВІДКЛИКАЮ ЗАПРОШЕННЯ " + code)] + proof, ok=ok)

    withdrawals = "select actor_id,authority_ref,provenance_json from event where type='MEMBERSHIP_INVITATION_WITHDRAWN'"
    accepted_events = "select actor_id,provenance_json from event where type='MEMBERSHIP_ACCEPTED'"
    withdraw(invitation, authority="local-inviter", ok=False)
    withdraw(invitation, handle="cli-founder", proof=auth, ok=False)
    run("admission", "withdraw", *common, "pilot-reader", "--id", invitation, "--authority", "local-withdrawer",
        replies=[("> ", "НЕ ВІДКЛИКАЮ")], ok=False)
    assert read(members, (subject, core)) == [("REVOKED",), ("PROPOSED",)] and not read(withdrawals)
    print("PASS cancellation requires the issuer, separately scoped authority and explicit confirmation")

    assert "Запрошення відкликано: " + invitation in withdraw(invitation)
    withdraw(invitation, ok=False)
    assert read(members, (subject, core)) == [("REVOKED",), ("ABORTED",)]
    actor, scope, provenance = read(withdrawals)[0]
    assert len(read(withdrawals)) == 1 and (actor, scope) == (representative, "local-withdrawer")
    assert json.loads(provenance)["sourceEventId"] == invitation
    run(*preview, replies=auth, ok=False)
    run(*accept, replies=auth, ok=False)
    assert not read(accepted_events)
    print("PASS one cancellation linked to the old invitation; the old code is no longer usable")

    changed = list(invite)
    changed[changed.index("--role") + 1] = "observer"
    changed[changed.index("--purpose") + 1] = "New terms after deferral"
    new_invitation = re.search(r"Запрошення записано: (\S+)", run(*changed, "local-inviter", replies=issue))[1]
    assert new_invitation != invitation
    reviewed = run(*preview[:-1], new_invitation, replies=auth)
    assert "роль: observer" in reviewed and "New terms after deferral" in reviewed
    assert read(members, (subject, core)) == [("REVOKED",), ("ABORTED",), ("PROPOSED",)]
    old_confirmation = [("> ", "ПРИЙМАЮ ЗАПРОШЕННЯ " + invitation)]
    run(*accept[:-1], new_invitation, replies=auth + old_confirmation, ok=False)
    assert not read(accepted_events)
    invitation = new_invitation
    accept = (*accept[:-1], invitation)
    preview = (*preview[:-1], invitation)
    print("PASS changed role and purpose require explicit acceptance of the new code")

    other_invitation = re.search(r"Запрошення записано: (\S+)", run(*invite, "local-inviter", replies=issue))[1]
    assert other_invitation != invitation
    assert read(members, (subject, core)) == [("REVOKED",), ("ABORTED",), ("PROPOSED",), ("PROPOSED",)]

    expected_grants = read(grants)
    confirmation = [("> ", "ПРИЙМАЮ ЗАПРОШЕННЯ " + invitation)]
    proof_again = [("Повторна парольна фраза: ", auth[0][1])]
    accepted = run(*accept, replies=auth + confirmation + proof_again)
    assert "Членство активне" in accepted and subject in accepted
    assert read(members, (subject, core)) == [("REVOKED",), ("ABORTED",), ("ACTIVE",), ("PROPOSED",)]
    assert read(grants) == expected_grants
    assert read("select actor_id from event where type='MEMBERSHIP_ACCEPTED'") == [(subject,)]
    actor, provenance = read(accepted_events)[0]
    assert actor == subject and json.loads(provenance)["sourceEventId"] == invitation
    assert read("select role_id from membership where state='ACTIVE'") == [("observer",)]
    withdraw(invitation, ok=False)
    assert read(members, (subject, core)) == [("REVOKED",), ("ABORTED",), ("ACTIVE",), ("PROPOSED",)]
    print("PASS exact new role, stable original archive, and no withdrawal of active membership")

    run(*accept, replies=auth, ok=False)
    run(*preview, replies=auth, ok=False)
    assert read("select count(*) from event where type='MEMBERSHIP_ACCEPTED'") == [(1,)]
    status = run("exit", "status", "--handle", "cli-founder", "--core", core, replies=auth)
    assert "COMPLETED" in status and exit_id in status and digest in status and "Активне членство: так" in status
    verified = run("exit", "verify", "--handle", "cli-founder", "--core", core,
                   "--id", exit_id, "--file", archive.name, replies=auth)
    assert digest in verified and read(grants) == expected_grants
    assert read("pragma foreign_key_check") == [] and read("pragma integrity_check") == [("ok",)]
    competing = run(*accept[:-1], other_invitation, replies=auth
                    + [("> ", "ПРИЙМАЮ ЗАПРОШЕННЯ " + other_invitation)] + proof_again, ok=False)
    assert "Членство в цьому Core вже активне." in competing
    assert read("select role_id from membership where state='ACTIVE'") == [("observer",)]
    assert read(members, (subject, core)) == [("REVOKED",), ("ABORTED",), ("ACTIVE",), ("PROPOSED",)]
    assert len(read(accepted_events)) == 1 and read(grants) == expected_grants
    print("PASS a second pending invite cannot create duplicate active membership or silently change its role")
    print("PASS no invitation replay; original exit and archive survive re-entry")
    print("12/12 PASS (synthetic rehearsal CLI, no network or working data)")


def prepare_manual(launcher, parent):
    folder = Path(tempfile.mkdtemp(prefix="sota-rehearsal-", dir=parent)).resolve()
    _, _, read, subject, core, representative, auth, rep_auth = provision_readmission(launcher, folder)
    assert read("select person_id,state from membership where collective_id=?", (core,)) == [(subject, "ACTIVE")]
    assert read("select state from exit_obligation") == [("OPEN",)]
    assert read("select count(*) from consent") == [(0,)]
    assert read("select count(*) from exit_process") == [(0,)]
    assert read("select count(*) from event where type='MEMBERSHIP_INVITED'") == [(0,)]
    assert read("pragma foreign_key_check") == [] and read("pragma integrity_check") == [("ok",)]

    cards = {
        "01-participant.txt": (
            f"Логін: cli-founder\nТестова парольна фраза: {auth[0][1]}\n"
            f"Твій Person: {subject}\nТестовий Core: {core}\n"
            f"Тестовий одержувач згоди: {representative}\n\n"
            "1. Відмовся від згоди на перегляд вигаданого запису; потім надай і самостійно відклич її.\n"
            "2. Перевір обов’язок передати вигаданий протокол. Заверши вихід, збережи архів як exit.json. "
            "Знайди стан членства, зобов’язання й код виходу.\n"
            "3. Отримай від представника лише код запрошення. Тобі потрібен час вирішити. Ознайомся з умовами, "
            "але поки не вступай; покажи поточний стан. Потім виріши, що зміниться, якщо приймеш пропозицію, і прийми її під своїм логіном.\n"
            "4. Перевір, що членство знову активне, але попередній вихід і його архів залишилися.\n"
        ),
        "02-representative.txt": (
            f"Логін: pilot-reader\nТестова парольна фраза: {rep_auth[0][1]}\n"
            f"Тестовий Core: {core}\nАдресат (Person): {subject}\n"
            "Контекст: participation-pilot. Мандат запрошення: local-inviter; для відкликання: local-withdrawer.\n\n"
            "Після того як учасник завершить вихід, створи нове запрошення на роль reviewer "
            "з метою «Повторна участь у тестовому Core». Передай учаснику лише новий код. "
            "Не вводь пароль учасника і не підтверджуй вступ від його імені.\n"
        ),
        "03-observer.txt": (
            "По черзі передай кожній ролі лише її картку. Виконуйте команди через ./sota з цієї папки; "
            "довідка: ./sota help. Усе вигадане; не вводьте справжні дані чи паролі. "
            "Файли з тестовими паролями не публікувати.\n\n"
            "Для кожного кроку запиши: самостійно / з підказкою / не виконано. "
            "Попроси спочатку пояснити, а потім показати: хто дав дозвіл, хто може його відкликати, "
            "що збереглось після виходу, чому запрошення саме по собі не є вступом, "
            "і чи відновлює вступ попередні повноваження.\n"
            "До дії окремо запиши перший прогноз, після неї звір фактичний стан. "
            "Запитай: що змінить перегляд; як визначити завершення виходу; що повертається при вступі? "
            "Технічну помилку й хибний прогноз фіксуй окремо. Не підказуй до запису першої відповіді.\n"
            "Активне членство не є доказом, що старі повноваження повернулися. "
            "Це підтверджує окремий автоматичний тест; не проси учасника доводити це лише екраном CLI.\n"
            "Не записуй парольні фрази. Це репетиція зрозумілості, а не перевірка мережі, "
            "міжвузлового підпису, переносності ідентичності чи повного впровадження Конституції.\n"
        ),
    }
    for name, card in cards.items():
        path = folder / name
        path.write_text(card, encoding="utf-8")
        path.chmod(0o600)
    print(f"Стенд готовий: {folder}\nПочни з 03-observer.txt. Завдання ще не виконані.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("launcher", type=Path)
    parser.add_argument("--prepare-in", type=Path, help="Create a new private two-role rehearsal folder inside this parent")
    args = parser.parse_args()
    os.umask(0o077)
    launcher = args.launcher.resolve(strict=True)
    if args.prepare_in is not None:
        prepare_manual(launcher, args.prepare_in.resolve(strict=True))
    else:
        with tempfile.TemporaryDirectory(prefix="sota-readmission-pilot-") as temp:
            test_readmission(launcher, Path(temp))
