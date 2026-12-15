"""Run the synthetic Constitution pilot against an installed local SOTA CLI."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import pty
import select
import signal
import shlex
import secrets
import sqlite3
import tempfile
import time

def terminal(command, replies, expected_success, environment):
    pid, fd = pty.fork()
    if pid == 0:
        os.execvpe(command[0], command, environment)
    output = b''
    transcript = b''
    pending = list(replies)
    deadline = time.monotonic() + 30
    status = None
    try:
        while status is None:
            assert time.monotonic() < deadline, 'CLI timed out'
            if select.select([fd], [], [], 0.1)[0]:
                try:
                    chunk = os.read(fd, 65536)
                except OSError:
                    chunk = b''
                output += chunk
                transcript += chunk
                if pending and pending[0][0].encode() in output:
                    prompt, answer = pending.pop(0)
                    output = output.split(prompt.encode(), 1)[1]
                    os.write(fd, (answer + '\n').encode())
            ended, result = os.waitpid(pid, os.WNOHANG)
            if ended:
                status = result
        signing_password = environment.get('SOTA_P10_SIGNING_PASSWORD')
        if signing_password:
            assert signing_password.encode() not in transcript
        assert not pending, 'CLI exited before expected prompt'
        assert (os.waitstatus_to_exitcode(status) == 0) == expected_success, 'Unexpected CLI exit status'
    finally:
        os.close(fd)
        if status is None:
            os.kill(pid, signal.SIGKILL)
            os.waitpid(pid, 0)
    return transcript.decode('utf-8', errors='replace')


def provision(launcher, folder):
    db = folder / "pilot.sqlite"
    secret = "fixture-" + secrets.token_hex(24)
    other_secret = "fixture-" + secrets.token_hex(24)

    def run(*args, replies=(), ok=True):
        output = terminal([str(launcher), *args, "--db", str(db)], replies, ok, os.environ.copy())
        assert secret not in output and other_secret not in output, "Test secret was echoed"
        return output

    def read(sql, values=()):
        assert db.is_file()
        with sqlite3.connect(db.as_uri() + "?mode=ro", uri=True) as conn:
            return conn.execute(sql, values).fetchall()

    launch = run("demo")
    subject = re.search(r"(?m)^Person: (\S+)", launch)[1]
    core = re.search(r"(?m)^Core: (\S+)", launch)[1]
    def setup(password):
        return [("Нова парольна фраза (12–1024 символи): ", password), ("Повторіть парольну фразу: ", password)]

    auth = [("Локальна парольна фраза: ", secret)]
    other_auth = [("Локальна парольна фраза: ", other_secret)]
    run("auth", "enroll", "--person", subject, "--handle", "cli-founder",
        replies=[("> ", "ПРИВ'ЯЗАТИ " + subject)] + setup(secret))
    other_output = run("auth", "create", "--handle", "pilot-reader", replies=setup(other_secret))
    recipient = re.search(r"Created local Person (\S+)", other_output)[1]
    assert recipient != subject
    obligation_id = "pilot-handover"
    with sqlite3.connect(db) as fixture:
        fixture.execute("PRAGMA foreign_keys=ON")
        fixture.execute("insert into exit_obligation(obligation_id,person_id,core_id,description,state) "
                        "values (?,?,?,?,?)",
                        (obligation_id, subject, core, "Передати вигаданий протокол", "OPEN"))
    db.chmod(0o600)
    return run, read, subject, core, recipient, obligation_id, auth, other_auth


def run_pilot(launcher, folder):
    run, read, subject, core, recipient, obligation_id, auth, other_auth = provision(launcher, folder)
    archive = folder / "exit.json"
    print("PASS two distinct synthetic identities provisioned through CLI")

    grant = ("consent", "grant", "--handle", "cli-founder", "--recipient", recipient,
             "--purpose", "Review a synthetic participation record",
             "--context", "constitution-pilot", "--action", "review-pilot-record")
    assert read("select consent_id from consent") == []
    refused = run(*grant, replies=auth + [("> ", "НЕ ПОГОДЖУЮСЯ")], ok=False)
    assert "УМОВИ ЗГОДИ" in refused and read("select consent_id from consent") == []
    print("PASS declining disclosed terms stores no consent")
    accepted = run(*grant, replies=auth + [("> ", "НАДАЮ ЗГОДУ")])
    consent = re.search(r"Згоду записано: (\S+)", accepted)[1]
    terms = read("select subject_person_id, recipient_id, purpose, scope_json, context_json, revoked_at "
                 "from consent where consent_id=?", (consent,))[0]
    assert terms[:3] == (subject, recipient, "Review a synthetic participation record")
    assert "review-pilot-record" in terms[3] and "person:" + subject in terms[3]
    assert "constitution-pilot" in terms[4] and terms[5] is None
    print("PASS one explicit consent persisted with exact participant, purpose, action and context")

    revoke = ("consent", "revoke", "--id", consent, "--handle")
    run(*revoke, "pilot-reader", replies=other_auth, ok=False)
    assert read("select revoked_at from consent where consent_id=?", (consent,)) == [(None,)]
    run(*revoke, "cli-founder", replies=auth + [("> ", "ВІДКЛИКАЮ ЗГОДУ " + consent)])
    listed = run("consent", "list", "--handle", "cli-founder", replies=auth)
    assert consent in listed and "revoked=true" in listed
    print("PASS only the subject can revoke; a fresh launch sees revocation")

    obligations = ("exit", "obligations", "--handle", "cli-founder", "--core", core)
    assert 'state: OPEN' in run(*obligations, replies=auth)
    leave = ("exit", "leave", "--handle", "cli-founder", "--core", core, "--out", str(archive))
    members = "select state from membership where person_id=? and collective_id=?"
    assert read(members, (subject, core)) == [("ACTIVE",)]
    declined_exit = run(*leave, replies=auth + [("> ", "НЕ ВИХОДЖУ")], ok=False)
    assert "Локальний обліковий запис та ідентичність залишаться." in declined_exit
    assert "деякі етапи вже могли відбутися" in declined_exit
    assert not archive.exists() and read("select stage from exit_process") == []
    assert read(members, (subject, core)) == [("ACTIVE",)]
    print("PASS declining exit retains active membership without an exit record")

    assert read("select state from exit_obligation where obligation_id=?", (obligation_id,)) == [("OPEN",)]
    status = ("exit", "status", "--handle", "cli-founder", "--core", core)
    confirmation = auth + [("> ", "ВИХОДЖУ З CORE " + core)]
    archive.write_text("fixture existing output must not be overwritten", encoding="utf-8")
    run(*leave, replies=confirmation, ok=False)
    assert archive.read_text(encoding="utf-8") == "fixture existing output must not be overwritten"
    assert read(members, (subject, core)) == [("ACTIVE",)]
    assert read("select stage from exit_process") == [("EXPORT_READY",)]
    assert read("select state from exit_obligation where obligation_id=?", (obligation_id,)) == [("RETAINED",)]
    waiting = run(*status, replies=auth)
    assert "EXPORT_READY" in waiting and "Активне членство: так" in waiting
    assert "повторіть exit leave з новим шляхом --out" in waiting
    assert "exit archive лише копіює архів і не припиняє членство" in waiting
    assert "не підтверджує його доставку у файл" in waiting
    assert "Ця команда показує локальний стан і не виконує етапів виходу." in waiting
    print("PASS blocked archive delivery did not overwrite file; membership active and retention recorded")
    # Follow the CLI hint and leave the pre-existing file intact.
    new_archive = folder / "exit-retried.json"
    resumed = run(*leave[:-1], str(new_archive), replies=confirmation)
    assert "Перевірте файл через exit verify" in resumed and "exit obligations" in resumed
    assert archive.read_text(encoding="utf-8") == "fixture existing output must not be overwritten"
    archive = new_archive
    assert read(members, (subject, core)) == [("REVOKED",)]
    exit_id, stage = read("select exit_id,stage from exit_process")[0]
    assert stage == "COMPLETED"
    print("PASS voluntary exit closed the selected membership")
    final_status = run(*status, replies=auth)
    assert "COMPLETED" in final_status and "Активне членство: ні" in final_status
    assert "повторіть exit leave" not in final_status
    assert "Жоден етап виходу не виконувався." not in final_status
    assert "Ця команда показує локальний стан і не виконує етапів виходу." in final_status
    duties = run(*obligations, replies=auth)
    assert 'Obligation: "' + obligation_id + '"; state: RETAINED' in duties
    assert read("select count(*) from exit_process") == [(1,)]
    print("PASS completed exit retains the known obligation; status does not deny earlier steps")
    verified = run("exit", "verify", "--handle", "cli-founder", "--core", core,
                   "--id", exit_id, "--file", str(archive), replies=auth)
    digest = hashlib.sha256(archive.read_bytes()).hexdigest()
    assert digest in verified and archive.stat().st_mode & 0o777 == 0o600
    assert read("select sha256 from exit_archive") == [(digest,)]
    print("PASS participant authenticated after exit and verified own private archive")
    assert read("select count(*) from person") == [(2,)]
    assert read("select count(*) from identity where person_id=?", (subject,)) == [(1,)]
    assert read("select count(*) from action") == [(1,)]  # Only the bootstrap demo action.
    assert read("pragma foreign_key_check") == [] and read("pragma integrity_check") == [("ok",)]
    print("PASS identity and demo history retained; no extra actions or SQLite violations")
    print("10/10 PASS (synthetic local CLI, no network or working data)")

def prepare_manual(launcher, parent):
    folder = Path(tempfile.mkdtemp(prefix="sota-pilot-", dir=parent)).resolve()
    _, read, subject, core, recipient, _, auth, _ = provision(launcher, folder)
    assert read("select person_id,state from membership where collective_id=?", (core,)) == [(subject, "ACTIVE")]
    assert read("select state from exit_obligation") == [("OPEN",)]
    assert read("select count(*) from consent") == [(0,)]
    assert read("pragma foreign_key_check") == [] and read("pragma integrity_check") == [("ok",)]
    wrapper = folder / "sota"
    wrapper.write_text(
        "#!/bin/sh\nset -eu\numask 077\n"
        'here="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"\n'
        'cd -- "$here"\n'
        'test -f pilot.sqlite && test ! -L pilot.sqlite && test -s pilot.sqlite || '
        '{ echo "Немає тестової бази." >&2; exit 2; }\n'
        'case "${1-}" in help|consent|exit) ;; *) '
        'echo "Дозволено лише help, consent та exit." >&2; exit 2;; esac\n'
        'need_out=no\n'
        'for arg do\n'
        '  case "$arg" in --db|--db=*) echo "Базу змінювати не можна." >&2; exit 2;; esac\n'
        '  if [ "$need_out" = yes ]; then\n'
        '    case "$arg" in ""|.*|*/*|-*) echo "Вкажи нове ім’я файла в цій папці." >&2; exit 2;; esac\n'
        '    need_out=no\n'
        '  else\n'
        '    case "$arg" in --out) need_out=yes;; --out=*) echo "Введи --out окремо від імені." >&2; exit 2;; esac\n'
        '  fi\n'
        'done\n'
        'test "$need_out" = no || exit 2\n'
        f'exec {shlex.quote(str(launcher))} "$@" --db "$here/pilot.sqlite"\n',
        encoding="utf-8",
    )
    wrapper.chmod(0o700)
    (folder / "participant.txt").write_text(
        "СОТА ОС: локальний пілот на вигаданих даних\n\n"
        "Працюй з цієї папки. Для довідки виконай ./sota help.\n"
        "Логін учасника: cli-founder\n"
        f"Тестова парольна фраза: {auth[0][1]}\n"
        f"Тестовий Core: {core}\n"
        f"Тестовий отримувач згоди: {recipient}\n\n"
        "1. Відмовся від дозволу отримувачу переглянути вигаданий запис учасника. "
        "Поясни, хто й навіщо отримає доступ, і покажи, чи збережено згоду.\n"
        "2. Надай згоду на той самий перегляд, а потім передумай. Покажи поточний стан.\n"
        "3. Знайди своє тестове зобов’язання. Вийди лише з тестового Core і поясни, що залишилось.\n"
        "4. Під тією самою ідентичністю перевір створений локальний архів.\n\n"
        "Не використовуй справжні паролі, імена чи дані. Не пересилай цей файл.\n",
        encoding="utf-8",
    )
    (folder / "participant.txt").chmod(0o600)
    print(f"Стенд готовий: {folder}\nПочни з participant.txt. Завдання ще не виконані.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("launcher", type=Path)
    parser.add_argument("--prepare-in", type=Path, help="Create a new private manual-pilot folder inside this parent")
    args = parser.parse_args()
    launch = args.launcher.resolve(strict=True)
    os.umask(0o077)
    if args.prepare_in is not None:
        prepare_manual(launch, args.prepare_in.resolve(strict=True))
    else:
        with tempfile.TemporaryDirectory(prefix="sota-constitution-pilot-") as temp:
            run_pilot(launch, Path(temp))
