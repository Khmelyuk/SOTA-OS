"""Isolated, real-process checks for the Constitution readmission CLI."""
import argparse
from contextlib import ExitStack, contextmanager
import errno
import json
import os
from pathlib import Path
import pty
import re
import runpy
import select
import signal
import tempfile
import time


class Cli:
    def __init__(self, wrapper, args):
        self.pid, self.fd = pty.fork()
        if self.pid == 0:
            try:
                os.execv(str(wrapper), [str(wrapper), *args])
            finally:
                os._exit(127)
        self.buffer = b""
        self.transcript = b""
        self.status = None
        self.deadline = time.monotonic() + 45

    def read(self):
        timeout = self.deadline - time.monotonic()
        if timeout <= 0 or not select.select([self.fd], [], [], timeout)[0]:
            raise AssertionError("CLI process timed out")
        try:
            return os.read(self.fd, 65536)
        except OSError as exc:
            if exc.errno != errno.EIO:
                raise
            return b""

    def at(self, prompt):
        token = prompt.encode()
        while token not in self.buffer:
            chunk = self.read()
            assert chunk, f"CLI exited before reaching {prompt!r}"
            self.buffer += chunk
            self.transcript += chunk
        self.buffer = self.buffer.split(token, 1)[1]

    def send(self, value):
        os.write(self.fd, (value + "\n").encode())

    def answer(self, prompt, value):
        self.at(prompt)
        self.send(value)

    def finish(self, secrets):
        while chunk := self.read():
            self.transcript += chunk
        _, raw = os.waitpid(self.pid, 0)
        self.status = os.waitstatus_to_exitcode(raw)
        assert not any(secret.encode() in self.transcript for secret in secrets), "Secret echoed"
        return self.status, self.transcript.decode()

    def close(self):
        os.close(self.fd)
        if self.status is None:
            try:
                os.kill(self.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
            os.waitpid(self.pid, 0)


@contextmanager
def cli(wrapper, *args):
    child = Cli(wrapper, args)
    try:
        yield child
    finally:
        child.close()


def check(launcher, folder, scenario):
    fixture = runpy.run_path(str(Path(__file__).with_name("constitution-readmission-smoke.py")))
    terminal, wrapper, read, subject, core, representative, auth, rep_auth = fixture[
        "provision_readmission"
    ](launcher, folder)
    secrets = auth[0][1], rep_auth[0][1]
    common = ("--mode", "local-pilot", "--context", "participation-pilot", "--handle")

    def run(*args, replies):
        return terminal([str(wrapper), *args], replies, True, os.environ.copy())

    run("exit", "leave", "--handle", "cli-founder", "--core", core, "--out", "exit.json",
        replies=auth + [("> ", "ВИХОДЖУ З CORE " + core)])

    def invite(role):
        output = run("admission", "invite", *common, "pilot-reader", "--core", core,
                     "--person", subject, "--purpose", "Isolated concurrent readmission",
                     "--role", role, "--authority", "local-inviter",
                     replies=[("> ", "НАДСИЛАЮ ЗАПРОШЕННЯ " + subject)] + rep_auth)
        return re.search(r"Запрошення записано: (\S+)", output)[1]

    first = invite("reviewer")
    other = invite("observer") if scenario == "competing-invitations" else first
    grants_query = "select authority_id, state from authority order by authority_id"
    grants_before = read(grants_query)
    archive_before = (folder / "exit.json").read_bytes()
    with ExitStack() as stack:
        accept = stack.enter_context(cli(wrapper, "admission", "accept", *common, "cli-founder", "--id", first))
        is_double_accept = scenario in {"same-invitation", "competing-invitations"}
        if is_double_accept:
            second = stack.enter_context(cli(wrapper, "admission", "accept", *common, "cli-founder", "--id", other))
            right_role = "observer" if other != first else "reviewer"
        else:
            second = stack.enter_context(cli(wrapper, "admission", "withdraw", *common, "pilot-reader",
                                             "--id", first, "--authority", "local-withdrawer"))
        accept.answer(*auth[0])
        accept.answer("> ", "ПРИЙМАЮ ЗАПРОШЕННЯ " + first)
        accept.at("Повторна парольна фраза: ")
        if is_double_accept:
            second.answer(*auth[0])
            second.answer("> ", "ПРИЙМАЮ ЗАПРОШЕННЯ " + other)
            second.at("Повторна парольна фраза: ")
        else:
            second.answer("> ", "ВІДКЛИКАЮ ЗАПРОШЕННЯ " + first)
            second.at(rep_auth[0][0])

        # Both real processes reached their final prompt before either can write.
        assert read("select count(*) from event where type in ('MEMBERSHIP_ACCEPTED',"
                    "'MEMBERSHIP_INVITATION_WITHDRAWN')") == [(0,)]
        if scenario == "withdrawal-first":
            second.send(secrets[1])
            right = second.finish(secrets)
            accept.send(secrets[0])
            left = accept.finish(secrets)
        else:
            accept.send(secrets[0])
            second.send(secrets[0] if is_double_accept else secrets[1])
            left, right = accept.finish(secrets), second.finish(secrets)

    def rejected(result, expected):
        status, transcript = result
        # Report only bounded output after the final prompt, with fixture inputs redacted.
        tail = re.split(r"Повторна парольна фраза: |" + re.escape(rep_auth[0][0]), transcript)[-1]
        for value in (*secrets, subject, core, first, other, representative, str(folder)):
            tail = tail.replace(value, "<fixture>")
        diagnostic = " ".join(tail.split())[:600]
        assert status > 0 and expected in transcript, (
            f"{scenario}: expected {expected!r}, got exit {status}; {diagnostic!r}"
        )

    assert sum(result[0] == 0 for result in (left, right)) == 1, (
        f"{scenario}: expected exactly one committed action; exit codes {left[0]}, {right[0]}"
    )
    events = read("select type,actor_id,authority_ref,provenance_json from event where type in "
                  "('MEMBERSHIP_ACCEPTED','MEMBERSHIP_INVITATION_WITHDRAWN')")
    assert len(events) == 1, "Expected exactly one committed audit event"
    kind, actor, authority, provenance = events[0]
    active = read("select role_id from membership where state='ACTIVE' and person_id=? and collective_id=?",
                  (subject, core))
    if kind == "MEMBERSHIP_ACCEPTED":
        assert scenario != "withdrawal-first"
        winner = left if left[0] == 0 else right
        assert "Членство активне" in winner[1] and actor == subject
        code = first if left[0] == 0 else other
        assert active == [("reviewer" if left[0] == 0 else right_role,)]
        loser = right if left[0] == 0 else left
        rejected(loser, "Членство в цьому Core вже активне" if is_double_accept
                 else "Запрошення вже не очікує рішення")
    else:
        assert not is_double_accept and not active and right[0] == 0
        assert actor == representative and authority == "local-withdrawer"
        assert "Запрошення відкликано" in right[1]
        rejected(left, "запрошення вже не очікує рішення")
        code = first
    assert json.loads(provenance)["sourceEventId"] == code
    assert read(grants_query) == grants_before
    assert (folder / "exit.json").read_bytes() == archive_before
    assert read("pragma foreign_key_check") == [] and read("pragma integrity_check") == [("ok",)]
    print(f"PASS {scenario}: {kind}; one business result and one audit event")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("launcher", type=Path)
    args = parser.parse_args()
    launcher = args.launcher.resolve(strict=True)
    for scenario in ("same-invitation", "competing-invitations", "accept-vs-withdraw", "withdrawal-first"):
        with tempfile.TemporaryDirectory(prefix="sota-constitution-race-") as temp:
            check(launcher, Path(temp), scenario)
    print("4/4 PASS (synthetic local CLI, no working databases)")


if __name__ == "__main__":
    main()
