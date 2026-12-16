"""Packaged CLI -> signed P08 evidence -> independent local CLI decision."""
from hashlib import sha256
import os
from pathlib import Path
import re
import runpy
import secrets
import sqlite3
import subprocess
import sys
import tempfile

HERE = Path(__file__).resolve().parent
PROVISION = runpy.run_path(str(HERE / "constitution-pilot-smoke.py"))["provision"]
GRANT = runpy.run_path(str(HERE / "constitution-readmission-smoke.py"))["grant_fixture"]
TABLES = ("membership", "authority", "consent", "event", "sync_journal")


def counts(read):
    return [read("SELECT count(*) FROM " + table)[0][0] for table in TABLES]


def digest(db):
    return sha256(db.read_bytes()).hexdigest()


def invite(run, database, scope, founder, core, invitee, auth):
    GRANT(database, "smoke-inviter", core, founder, scope, ["membership.invite"],
          ["core:" + core, "membership-unit:local", "person:" + invitee])
    result = run("admission", "invite", "--mode", "local-pilot", "--context", scope,
                 "--handle", "cli-founder", "--core", core, "--person", invitee,
                 "--authority", "smoke-inviter", "--purpose", "Synthetic P08 decision",
                 replies=[("> ", "НАДСИЛАЮ ЗАПРОШЕННЯ " + invitee)] + auth)
    return re.search(r"Запрошення записано: (\S+)", result)[1]


def accept(run, scope, invitation, options=(), replies=(), ok=True):
    return run("admission", "accept", "--mode", "local-pilot", "--context", scope,
               "--handle", "pilot-reader", "--id", invitation, *options, replies=replies, ok=ok)


def confirm(auth, invitation):
    return auth + [("> ", "ПРИЙМАЮ ЗАПРОШЕННЯ " + invitation),
                   ("Повторна парольна фраза: ", auth[0][1])]


def sign_source(launcher, java, harness, folder, record, pin):
    run, read, founder, core, person, _, founder_auth, invitee_auth = PROVISION(launcher, folder)
    database = folder / "pilot.sqlite"
    scope = "p08-source"
    invitation = invite(run, database, scope, founder, core, person, founder_auth)
    keystore = folder / "synthetic.p12"
    keytool = str(java.with_name("keytool"))
    pass_option = ("-storepass:env", "SOTA_P08_SIGNING_PASSWORD")
    command = [keytool, "-keystore", str(keystore), "-alias", "invitee", *pass_option]
    subprocess.run(command + ["-genkeypair", "-keyalg", "Ed25519", "-dname", "CN=Synthetic P08",
                              "-storetype", "PKCS12", "-validity", "1", "-noprompt"],
                   check=True, capture_output=True, timeout=30)
    cert = subprocess.check_output(command + ["-exportcert"], timeout=30)
    pem = subprocess.check_output(["openssl", "x509", "-inform", "DER", "-pubkey", "-noout"],
                                  input=cert, timeout=15)
    pin.write_bytes(b"".join(pem.splitlines()[1:-1]))
    with sqlite3.connect(database) as connection:
        connection.execute("INSERT INTO actor_signing_key VALUES (?,?,?,?)",
                           ("PERSON", person, "p08-smoke-key", pin.read_text()))
    before = counts(read)
    opts = ("--signing-keystore", str(keystore), "--signing-alias", "invitee")
    accept(run, scope, invitation, opts, invitee_auth + [("> ", "НЕ ПРИЙМАЮ")], ok=False)
    assert counts(read) == before
    outcome = accept(run, scope, invitation, opts, confirm(invitee_auth, invitation))
    assert "Подію вступу підписано локальним ключем учасника." in outcome
    signature = read("SELECT event_id, signature FROM event WHERE type='MEMBERSHIP_ACCEPTED'")
    assert len(signature) == 1 and signature[0][1].startswith("ed25519:")
    assert counts(read)[2] == before[2] and counts(read)[1] == before[1]
    assert counts(read)[4] == before[4]
    saved = digest(database)
    harness("export", database, signature[0][0], record)
    assert digest(database) == saved
    print("PASS packaged CLI signs and persists its own acceptance; test export is read-only", flush=True)
    return person, invitation


def receive(launcher, harness, folder, record, pin, source_person, foreign_invitation):
    run, read, founder, core, person, _, founder_auth, invitee_auth = PROVISION(launcher, folder)
    database = folder / "pilot.sqlite"
    scope = "p08-receiver"
    original = counts(read)
    unchanged = digest(database)
    harness("verify", record, source_person, pin)
    assert counts(read) == original and digest(database) == unchanged
    assert read("SELECT state FROM membership WHERE person_id=?", (person,)) == []
    accept(run, scope, foreign_invitation, replies=invitee_auth, ok=False)
    assert counts(read) == original
    print("PASS evidence verification changes no receiver state; foreign invitation cannot admit", flush=True)
    local = invite(run, database, scope, founder, core, person, founder_auth)
    assert local != foreign_invitation and read("SELECT state FROM membership WHERE person_id=?", (person,)) == [
        ("PROPOSED",)
    ]
    pending = counts(read)
    accept(run, scope, local, replies=confirm(invitee_auth, local))
    assert read("SELECT state FROM membership WHERE person_id=?", (person,)) == [("ACTIVE",)]
    after = counts(read)
    assert after[:3] == pending[:3] and after[3] == pending[3] + 1 and after[4] == pending[4]
    assert read("PRAGMA integrity_check") == [("ok",)] and not read("PRAGMA foreign_key_check")
    print("PASS independent locally authorized invitation and fresh consent create one local acceptance", flush=True)


def main(launcher, java, verifier_classes):
    os.umask(0o077)
    os.environ["JAVA_HOME"] = str(java.parent.parent)
    os.environ["SOTA_P08_SIGNING_PASSWORD"] = secrets.token_hex(24)
    library = launcher.parent.parent / "lib" / "*"

    def harness(*args):
        command = [str(java), "-cp", str(verifier_classes) + os.pathsep + str(library),
                   "sotaos.api.collective.P08PackagedEvidenceSmoke", *map(str, args)]
        subprocess.run(command, check=True, timeout=30)

    with tempfile.TemporaryDirectory(prefix="p08-packaged-smoke-") as temp:
        root = Path(temp)
        source, receiver = root / "source", root / "receiver"
        source.mkdir()
        receiver.mkdir()
        record, pin = root / "record.json", root / "trusted-public-key.txt"
        person, invitation = sign_source(launcher, java, harness, source, record, pin)
        receive(launcher, harness, receiver, record, pin, person, invitation)


if __name__ == "__main__":
    main(*(Path(arg).resolve(strict=True) for arg in sys.argv[1:]))
