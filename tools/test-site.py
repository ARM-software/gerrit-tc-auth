#!/usr/bin/env python3
# Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
# SPDX-License-Identifier: Apache-2.0

"""Disposable HTTP Git smoke test: test-site.py HEADLESS_WAR MODULE_JAR."""
import os
import base64
import http.cookiejar
import json
import pathlib
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from test_site_admin import run_admin_checks


def run(*args, cwd=None, ok=True):
    result = subprocess.run(args, cwd=cwd, text=True, stdout=subprocess.PIPE,
                            stderr=subprocess.PIPE, env={**os.environ, "GIT_TERMINAL_PROMPT": "0"})
    if ok and result.returncode:
        raise RuntimeError(f"{args}: {result.stderr}")
    return result


def port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def main():
    if len(sys.argv) not in (3, 5) or (len(sys.argv) == 5 and sys.argv[3] != "--gitiles"):
        raise SystemExit("test-site.py HEADLESS_WAR MODULE_JAR [--gitiles GITILES_JAR]")
    war, module = (str(pathlib.Path(p).resolve(strict=True)) for p in sys.argv[1:3])
    proxy, direct, ssh = port(), port(), port()
    with tempfile.TemporaryDirectory(prefix="tcauth-smoke-") as tmp:
        site = pathlib.Path(tmp) / "site"
        run("java", "-jar", war, "init", "--batch", "--no-auto-start", "--skip-plugins", "-d", str(site))
        shutil.copyfile(module, site / "lib" / "tcauth.jar")
        if len(sys.argv) == 5:
            shutil.copyfile(pathlib.Path(sys.argv[4]).resolve(strict=True), site / "plugins" / "gitiles.jar")
        cfg = site / "etc" / "gerrit.config"
        def setting(key, value):
            run("git", "config", "--file", str(cfg), key, value)
        setting("gerrit.installModule", "com.googlesource.modules.tcauth.TcAuthModule")
        setting("gerrit.installBatchModule", "com.googlesource.modules.tcauth.TcAuthBatchModule")
        setting("httpd.filterClass", "com.googlesource.modules.tcauth.HttpOriginFilter")
        run("git", "config", "--file", str(cfg), "--unset-all", "httpd.listenUrl", ok=False)
        run("git", "config", "--file", str(cfg), "--add", "httpd.listenUrl", f"proxy-http://127.0.0.1:{proxy}/")
        run("git", "config", "--file", str(cfg), "--add", "httpd.listenUrl", f"http://127.0.0.1:{direct}/")
        setting("sshd.listenAddress", f"127.0.0.1:{ssh}")
        setting("gerrit.canonicalWebUrl", f"http://127.0.0.1:{proxy}/")
        setting("auth.type", "DEVELOPMENT_BECOME_ANY_ACCOUNT")
        (site / "etc" / "trade-compliance.config").write_text(
            '[profile "demo"]\n access = 192.0.2.0/24 READ\n'
            '[profile "group-denied"]\n access = 192.0.2.0/24 READ\n denyGroup = global:Registered-Users\n groupDefault = yes\n')
        groups = run("git", f"--git-dir={site / 'git' / 'All-Projects.git'}", "show", "refs/meta/config:groups").stdout
        admin_uuid = next(line.split()[0] for line in groups.splitlines() if line.rstrip().endswith("Administrators"))
        all_work = pathlib.Path(tmp) / "all-projects"
        run("git", "init", str(all_work))
        run("git", "config", "user.name", "Smoke Test", cwd=all_work)
        run("git", "config", "user.email", "smoke@example.invalid", cwd=all_work)
        all_repo = site / "git" / "All-Projects.git"
        run("git", "fetch", str(all_repo), "refs/meta/config", cwd=all_work)
        run("git", "checkout", "-b", "config", "FETCH_HEAD", cwd=all_work)
        run("git", "config", "--file", "project.config", "--add", "access.refs/*.owner", "group Administrators", cwd=all_work)
        run("git", "config", "--file", "project.config", "--add", "access.refs/meta/config.push", "group Administrators", cwd=all_work)
        run("git", "config", "--file", "project.config", "--add", "access.refs/meta/config.forgeAuthor", "group Administrators", cwd=all_work)
        run("git", "config", "--file", "project.config", "--add", "access.refs/meta/config.forgeCommitter", "group Administrators", cwd=all_work)
        run("git", "add", "project.config", cwd=all_work)
        run("git", "commit", "-m", "Enable smoke administration", cwd=all_work)
        run("git", "push", str(all_repo), "HEAD:refs/meta/config", cwd=all_work)
        repo = site / "git" / "tc-smoke.git"
        work = pathlib.Path(tmp) / "work"
        run("git", "init", "--bare", str(repo))
        run("git", "init", str(work))
        run("git", "config", "user.name", "Smoke Test", cwd=work)
        run("git", "config", "user.email", "smoke@example.invalid", cwd=work)
        (work / "README").write_text("smoke\n")
        run("git", "add", "README", cwd=work)
        run("git", "commit", "-m", "Seed", cwd=work)
        run("git", "branch", "-M", "master", cwd=work)
        run("git", "push", str(repo), "HEAD:refs/heads/master", cwd=work)
        run("git", f"--git-dir={repo}", "symbolic-ref", "HEAD", "refs/heads/master")
        run("git", "checkout", "--orphan", "config", cwd=work)
        run("git", "rm", "-rf", ".", cwd=work)
        (work / "project.config").write_text('[plugin "trade-compliance"]\n classification = demo\n[access "refs/*"]\n owner = group Registered Users\n[access "refs/heads/*"]\n push = group Administrators\n[access "refs/meta/config"]\n push = group Administrators\n push = group Registered Users\n submit = group Registered Users\n label-Code-Review = -2..+2 group Registered Users\n forgeAuthor = group Administrators\n forgeAuthor = group Registered Users\n forgeCommitter = group Administrators\n forgeCommitter = group Registered Users\n')
        (work / "groups").write_text(f"{admin_uuid}\tAdministrators\nglobal:Registered-Users\tRegistered Users\n")
        run("git", "add", "project.config", "groups", cwd=work)
        run("git", "commit", "-m", "Configure", cwd=work)
        run("git", "push", str(repo), "HEAD:refs/meta/config", cwd=work)
        readonly = site / "git" / "tc-readonly.git"
        run("git", "clone", "--bare", str(repo), str(readonly))
        (work / "project.config").write_text((work / "project.config").read_text() + '\n[project]\n state = READ_ONLY\n')
        run("git", "add", "project.config", cwd=work)
        run("git", "commit", "-m", "Set project read only", cwd=work)
        run("git", "push", str(readonly), "HEAD:refs/meta/config", cwd=work)
        private = site / "git" / "tc-private.git"
        run("git", "clone", "--bare", str(repo), str(private))
        (work / "project.config").write_text('[access "refs/*"]\n read = block group Anonymous Users\n')
        (work / "groups").write_text('global:Anonymous-Users\tAnonymous Users\n')
        run("git", "add", "project.config", "groups", cwd=work)
        run("git", "commit", "-m", "Deny anonymous reads", cwd=work)
        run("git", "push", str(private), "HEAD:refs/meta/config", cwd=work)
        restricted = site / "git" / "tc-group.git"
        run("git", "clone", "--bare", str(repo), str(restricted))
        (work / "project.config").write_text('[plugin "trade-compliance"]\n classification = group-denied\n[access "refs/heads/*"]\n push = group Administrators\n')
        run("git", "add", "project.config", cwd=work)
        run("git", "commit", "-m", "Require policy group", cwd=work)
        run("git", "push", str(restricted), "HEAD:refs/meta/config", cwd=work)
        log = pathlib.Path(tmp) / "daemon.log"
        with log.open("w") as out:
            daemon = subprocess.Popen(["java", "-jar", war, "daemon", "-d", str(site), "--console-log"], stdout=out, stderr=subprocess.STDOUT)
            try:
                deadline = time.monotonic() + 90
                while time.monotonic() < deadline:
                    if daemon.poll() is not None:
                        raise RuntimeError("Gerrit exited: " + log.read_text())
                    try:
                        urllib.request.urlopen(f"http://127.0.0.1:{direct}/config/server/version", timeout=1).close()
                        break
                    except (OSError, urllib.error.URLError):
                        time.sleep(0.5)
                else:
                    raise RuntimeError("Gerrit did not start: " + log.read_text())
                url = f"http://127.0.0.1:{proxy}/tc-smoke"
                allowed = run("git", "-c", "http.extraHeader=X-Forwarded-For: 192.0.2.7", "ls-remote", url, ok=False)
                if allowed.returncode or "refs/heads/master" not in allowed.stdout:
                    raise RuntimeError("allowed fetch failed: " + allowed.stderr)
                cloned = pathlib.Path(tmp) / "http-clone"
                run("git", "-c", "http.extraHeader=X-Forwarded-For: 192.0.2.7", "clone", url, str(cloned))
                if (cloned / "README").read_text() != "smoke\n":
                    raise RuntimeError("HTTP upload-pack transfer returned unexpected content")
                run("git", "ls-remote", f"http://127.0.0.1:{direct}/tc-smoke")
                run("git", "-c", "http.extraHeader=X-Forwarded-For: 192.0.2.7", "ls-remote", f"http://127.0.0.1:{proxy}/missing", ok=False)
                private_read = run("git", "-c", "http.extraHeader=X-Forwarded-For: 192.0.2.7", "ls-remote", f"http://127.0.0.1:{proxy}/tc-private", ok=False)
                if private_read.returncode == 0 and "refs/heads/master" in private_read.stdout:
                    raise RuntimeError("ordinary ACL denial did not hide private repository")
                if "outcome=policy_denied" in log.read_text():
                    raise RuntimeError("allowed or missing-project probe emitted a policy denial")
                if len(sys.argv) == 5:
                    gitiles = f"http://127.0.0.1:{proxy}/plugins/gitiles/tc-smoke/+/refs/heads/master/README?format=TEXT"
                    allowed_page = urllib.request.Request(gitiles, headers={"X-Forwarded-For": "192.0.2.7"})
                    with urllib.request.urlopen(allowed_page, timeout=10) as response:
                        if base64.b64decode(response.read()) != b"smoke\n":
                            raise RuntimeError("Gitiles returned unexpected repository content")
                    denied_page = urllib.request.Request(gitiles, headers={"X-Forwarded-For": "203.0.113.10"})
                    try:
                        with urllib.request.urlopen(denied_page, timeout=10) as response:
                            denied_body = response.read()
                    except urllib.error.HTTPError as error:
                        denied_body = error.read()
                    if base64.b64encode(b"smoke\n") in denied_body:
                        raise RuntimeError("Gitiles disclosed content to a denied origin")
                denied = run("git", "-c", "http.extraHeader=X-Forwarded-For: 203.0.113.10", "ls-remote", url, ok=False)
                if denied.returncode == 0:
                    raise RuntimeError("denied fetch succeeded")
                denied_listing = urllib.request.Request(f"http://127.0.0.1:{proxy}/projects/", headers={"X-Forwarded-For": "203.0.113.10"})
                with urllib.request.urlopen(denied_listing, timeout=10) as response:
                    if "tc-smoke" in json.loads(response.read().decode()[5:]):
                        raise RuntimeError("project listing exposed a denied project")
                time.sleep(0.2)
                records = [line for line in log.read_text().splitlines() if "outcome=policy_denied" in line]
                if len(records) != 1 or not all(field in records[0] for field in (
                    "transport=http", "service=git-upload-pack", "project=tc-smoke",
                    "client_ip=203.0.113.10", "required=READ", "effective=NONE",
                    "reason=origin_limit", "classifications=demo", "generation=1")):
                    raise RuntimeError("unexpected audit records: " + repr(records))
                # First account is the site's administrator. Its credentials and keys exist only
                # in this disposable site and temporary directory.
                cookies = http.cookiejar.CookieJar()
                client = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cookies))
                base = f"http://127.0.0.1:{direct}"
                def request(path, data=None, method=None, raw=False, forwarded=False):
                    headers = {"X-Forwarded-For": "192.0.2.7"} if forwarded else {}
                    if data is not None:
                        headers["Content-Type"] = "text/plain" if raw else "application/json"
                        headers["X-Gerrit-Auth"] = next(c.value for c in cookies if c.name == "XSRF_TOKEN")
                    payload = (data.encode() if raw else json.dumps(data).encode()) if data is not None else None
                    target = f"http://127.0.0.1:{proxy}" if forwarded else base
                    req = urllib.request.Request(target + path, data=payload,
                                                 method=method, headers=headers)
                    with client.open(req, timeout=30) as response:
                        return response.read()
                request("/login/?action=create_account")
                request("/")
                request("/accounts/self/username", {"username": "smoke"}, "PUT")
                try:
                    request("/projects/tc-child-denied", {"parent": "tc-smoke"}, "PUT", forwarded=True)
                except urllib.error.HTTPError as error:
                    body = error.read().decode(errors="replace").lower()
                    if error.code not in (403, 409) or "trade compliance" not in body:
                        raise RuntimeError(f"unexpected project creation denial: {error.code} {body}")
                else:
                    raise RuntimeError("read-only origin created a child project")
                if (site / "git" / "tc-child-denied.git").exists():
                    raise RuntimeError("denied child project left a repository")
                request("/projects/tc-child-allowed", {"parent": "tc-smoke"}, "PUT")
                if not (site / "git" / "tc-child-allowed.git").exists():
                    raise RuntimeError("writable origin failed to create a child project")
                key = pathlib.Path(tmp) / "ssh_key"
                run("ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", str(key))
                request("/accounts/self/sshkeys", key.with_suffix(".pub").read_text(), "POST", raw=True)
                ssh_command = f"ssh -i {key} -o IdentitiesOnly=yes -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -p {ssh}"
                env = {**os.environ, "GIT_SSH_COMMAND": ssh_command, "GIT_TERMINAL_PROMPT": "0"}
                ssh_url = "ssh://smoke@127.0.0.1/tc-smoke"
                check = subprocess.run(["git", "ls-remote", ssh_url], env=env, text=True, capture_output=True)
                if check.returncode or "refs/heads/master" not in check.stdout:
                    raise RuntimeError("authenticated SSH fetch failed: " + check.stderr)
                run_admin_checks(run, request, tmp, ssh_url, env, base)
                group_denied = subprocess.run(["git", "ls-remote", "ssh://smoke@127.0.0.1/tc-group"], env=env, text=True, capture_output=True)
                if group_denied.returncode == 0:
                    raise RuntimeError("group-denied SSH fetch succeeded")
                records = [line for line in log.read_text().splitlines() if "outcome=policy_denied" in line]
                if len(records) != 2 or not all(field in records[-1] for field in (
                    "transport=ssh", "service=git-upload-pack", "project=tc-group", "reason=group_denied_or_unavailable")):
                    raise RuntimeError("unexpected SSH audit records: " + repr(records))
                run("git", "checkout", "-B", "smoke-push", "master", cwd=work)
                (work / "README").write_text("changed\n")
                run("git", "commit", "-am", "Exercise push", cwd=work)
                readonly_push = subprocess.run(["git", "push", "ssh://smoke@127.0.0.1/tc-readonly", "HEAD:refs/heads/master"], cwd=work, env=env, text=True, capture_output=True)
                if readonly_push.returncode == 0:
                    raise RuntimeError("native read-only project accepted a push from trusted origin")
                group_push = subprocess.run(["git", "push", "ssh://smoke@127.0.0.1/tc-group", "HEAD:refs/heads/master"], cwd=work, env=env, text=True, capture_output=True)
                if group_push.returncode == 0:
                    raise RuntimeError("group-denied SSH push succeeded")
                records = [line for line in log.read_text().splitlines() if "outcome=policy_denied" in line]
                if len(records) != 3 or not all(field in records[-1] for field in (
                    "transport=ssh", "service=git-receive-pack", "project=tc-group", "reason=group_denied_or_unavailable")):
                    raise RuntimeError("unexpected SSH push audit records: " + repr(records))
                push = subprocess.run(["git", "push", ssh_url, "HEAD:refs/heads/master"], cwd=work, env=env, text=True, capture_output=True)
                if push.returncode:
                    raise RuntimeError("authenticated SSH push failed: " + push.stderr)
                cookie = "; ".join(f"{c.name}={c.value}" for c in cookies)
                (work / "README").write_text("changed again\n")
                run("git", "commit", "-am", "Exercise HTTP push", cwd=work)
                http_push = run("git", "-c", f"http.extraHeader=Cookie: {cookie}", "-c", "http.extraHeader=X-Forwarded-For: 192.0.2.7", "push", url, "HEAD:refs/heads/master", cwd=work, ok=False)
                if http_push.returncode == 0:
                    raise RuntimeError("read-only origin allowed authenticated HTTP push")
                records = [line for line in log.read_text().splitlines() if "outcome=policy_denied" in line]
                if len(records) != 4 or not all(field in records[-1] for field in (
                    "transport=http", "service=git-receive-pack", "project=tc-smoke",
                    "client_ip=192.0.2.7", "required=WRITE", "effective=READ")):
                    raise RuntimeError("HTTP push did not reach policy check: " + repr(records) + http_push.stderr)
                change_response = request("/changes/", {"project": "tc-smoke", "branch": "master", "subject": "REST write smoke"}, "POST")
                change = json.loads(change_response.decode()[5:])["_number"]
                denied_search = urllib.request.Request(f"http://127.0.0.1:{proxy}/changes/?q=project:tc-smoke", headers={"X-Forwarded-For": "203.0.113.10"})
                with urllib.request.urlopen(denied_search, timeout=10) as response:
                    if json.loads(response.read().decode()[5:]):
                        raise RuntimeError("change search exposed denied project changes")
                request("/projects/tc-smoke/config", {"description": "writable origin"}, "PUT")
                for path, payload in (
                    ("/projects/tc-smoke/parent", {"parent": "All-Projects"}),
                    ("/projects/tc-smoke/config", {"description": "read only origin"}),
                    (f"/changes/{change}/revisions/current/review", {"message": "blocked review"}),
                ):
                    try:
                        request(path, payload, "POST" if path.endswith("/review") else "PUT", forwarded=True)
                    except urllib.error.HTTPError as error:
                        body = error.read().decode(errors="replace").lower()
                        if error.code != 403 or "trade compliance" not in body:
                            raise RuntimeError(f"unexpected REST denial for {path}: {error.code} {body}")
                    else:
                        raise RuntimeError("read-only origin allowed REST mutation: " + path)
                print("HTTP and SSH Git smoke tests passed")
            finally:
                daemon.terminate()
                try:
                    daemon.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    daemon.kill()
                    daemon.wait()


if __name__ == "__main__":
    main()
