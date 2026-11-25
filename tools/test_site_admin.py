# Copyright (C) 2026 Arm Limited or its affiliates and Contributors. All rights reserved.
# SPDX-License-Identifier: Apache-2.0

"""Additional administrative checks using test-site.py's disposable server."""
import json
import pathlib
import subprocess
import http.cookiejar
import urllib.request
import urllib.error


def run_admin_checks(run, request, tmp, ssh_url, env, base):
    capabilities = json.loads(request("/config/server/capabilities").decode()[5:])
    if "tcauth-tradeCompliance" not in capabilities:
        raise RuntimeError("namespaced Trade Compliance capability is not registered")

    checkout = pathlib.Path(tmp) / "admin-config"
    run("git", "init", str(checkout))
    run("git", "config", "user.name", "Administrative Test", cwd=checkout)
    run("git", "config", "user.email", "admin-test@example.invalid", cwd=checkout)

    def git(*args, ok=True):
        result = subprocess.run(["git", *args], cwd=checkout, env=env, text=True, capture_output=True)
        if ok and result.returncode:
            raise RuntimeError(f"git {args}: {result.stderr}")
        return result

    git("fetch", ssh_url, "refs/meta/config")
    git("checkout", "-b", "config", "FETCH_HEAD")
    config = checkout / "project.config"
    config.write_text(config.read_text() + "\n[description]\n text = ordinary config edit\n")
    git("add", "project.config")
    git("commit", "-m", "Edit ordinary project configuration")
    git("push", ssh_url, "HEAD:refs/meta/config")

    config.write_text(config.read_text().replace("classification = demo", "classification = demo\n classification = demo"))
    git("add", "project.config")
    git("commit", "-m", "Edit classification")
    git("push", ssh_url, "HEAD:refs/meta/config")

    cookies = http.cookiejar.CookieJar()
    client = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cookies))
    client.open(base + "/login/?action=create_account").close()
    client.open(base + "/").close()
    token = next(cookie.value for cookie in cookies if cookie.name == "XSRF_TOKEN")

    def owner_request(path, data, method, content_type="application/json"):
        req = urllib.request.Request(base + path, data=data.encode(), method=method,
            headers={"X-Gerrit-Auth": token, "Content-Type": content_type})
        with client.open(req, timeout=30) as response:
            return response.read()

    owner_request("/accounts/self/username", json.dumps({"username": "configowner"}), "PUT")
    key = pathlib.Path(tmp) / "owner_key"
    run("ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", str(key))
    owner_request("/accounts/self/sshkeys", key.with_suffix(".pub").read_text(), "POST", "text/plain")
    owner_env = dict(env)
    admin_key = pathlib.Path(tmp) / "ssh_key"
    owner_env["GIT_SSH_COMMAND"] = env["GIT_SSH_COMMAND"].replace(str(admin_key), str(key))
    owner_url = ssh_url.replace("smoke@", "configowner@")
    owner_work = pathlib.Path(tmp) / "owner-config"
    run("git", "clone", "--no-checkout", str(checkout), str(owner_work))
    run("git", "config", "user.name", "Config Owner", cwd=owner_work)
    run("git", "config", "user.email", "owner@example.invalid", cwd=owner_work)
    run("git", "checkout", "-B", "config", "origin/config", cwd=owner_work)
    owner_config = owner_work / "project.config"
    owner_config.write_text(owner_config.read_text() + "\n[plugin \"trade-compliance\"]\n removeInheritedClassification = demo\n")
    run("git", "add", "project.config", cwd=owner_work)
    run("git", "commit", "-m", "Attempt classification change\n\nChange-Id: I1111111111111111111111111111111111111111", cwd=owner_work)
    for destination in ("HEAD:refs/meta/config", "HEAD:refs/for/refs/meta/config"):
        result = subprocess.run(["git", "push", owner_url, destination], cwd=owner_work,
                                env=owner_env, text=True, capture_output=True)
        if result.returncode == 0:
            raise RuntimeError("ordinary owner changed classification via " + destination)
        if "classification" not in result.stderr.lower() and "trade compliance" not in result.stderr.lower():
            raise RuntimeError("owner denial did not reach classification validation: " + result.stderr)

    all_projects = pathlib.Path(tmp) / "all-projects-config"
    run("git", "init", str(all_projects))
    run("git", "config", "user.name", "Administrative Test", cwd=all_projects)
    run("git", "config", "user.email", "admin-test@example.invalid", cwd=all_projects)
    all_url = ssh_url.replace("/tc-smoke", "/All-Projects")

    def all_git(*args):
        result = subprocess.run(["git", *args], cwd=all_projects, env=env, text=True, capture_output=True)
        if result.returncode:
            raise RuntimeError(f"All-Projects git {args}: {result.stderr}")
        return result

    all_git("fetch", all_url, "refs/meta/config")
    all_git("checkout", "-b", "config", "FETCH_HEAD")
    all_config = all_projects / "project.config"
    all_git("config", "--file", str(all_config), "--add", "capability.tradeCompliance", "group Registered Users")
    run("python3", str(pathlib.Path(__file__).with_name("migrate-trade-compliance.py")), str(all_config))
    groups = all_projects / "groups"
    if "global:Registered-Users" not in groups.read_text():
        groups.write_text(groups.read_text() + "\nglobal:Registered-Users\tRegistered Users\n")
    all_git("add", "project.config", "groups")
    all_git("commit", "-m", "Migrate Trade Compliance grants")
    all_git("push", all_url, "HEAD:refs/meta/config")

    capabilities = json.loads(client.open(base + "/accounts/self/capabilities").read().decode()[5:])
    if not capabilities.get("tcauth-tradeCompliance"):
        raise RuntimeError("migrated capability not granted to registered owner: " + repr(capabilities))
    accepted = subprocess.run(["git", "push", owner_url, "HEAD:refs/meta/config"], cwd=owner_work,
                              env=owner_env, text=True, capture_output=True)
    if accepted.returncode:
        raise RuntimeError("migrated non-admin grant did not allow config push: " + accepted.stderr)

    owner_config.write_text(owner_config.read_text() + "\n[plugin \"trade-compliance\"]\n classification = demo\n")
    run("git", "add", "project.config", cwd=owner_work)
    run("git", "commit", "-m", "Review classification\n\nChange-Id: I2222222222222222222222222222222222222222", cwd=owner_work)
    review = subprocess.run(["git", "push", owner_url, "HEAD:refs/for/refs/meta/config"], cwd=owner_work,
                            env=owner_env, text=True, capture_output=True)
    if review.returncode:
        raise RuntimeError("eligible owner could not upload classification review: " + review.stderr)
    changes = json.loads(request("/changes/?q=change:I2222222222222222222222222222222222222222").decode()[5:])
    if len(changes) != 1:
        raise RuntimeError("classification review was not found")
    change = changes[0]["_number"]
    request(f"/changes/{change}/revisions/current/review", {"labels": {"Code-Review": 2}}, "POST")
    all_git("config", "--file", str(all_config), "--unset-all", "capability.tcauth-tradeCompliance")
    all_git("config", "--file", str(all_config), "--unset-all", "capability.tradeCompliance")
    all_git("add", "project.config")
    all_git("commit", "-m", "Revoke Trade Compliance grants")
    all_git("push", all_url, "HEAD:refs/meta/config")
    try:
        owner_request(f"/changes/{change}/submit", "{}", "POST")
    except urllib.error.HTTPError as error:
        reason = error.read().decode(errors="replace")
        if "classification" not in reason.lower() and "trade compliance" not in reason.lower():
            raise RuntimeError("submit failed before classification validation: " + reason)
    else:
        raise RuntimeError("revoked owner submitted classification change")
