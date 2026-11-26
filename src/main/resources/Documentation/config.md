# Installation and configuration

Copy `tcauth.jar` into `$site/lib`. Register the library in
`$site/etc/gerrit.config` and restart the daemon.

```ini
[gerrit]
    installModule = com.googlesource.modules.tcauth.TcAuthModule
    installBatchModule = com.googlesource.modules.tcauth.TcAuthBatchModule
[httpd]
    filterClass = com.googlesource.modules.tcauth.HttpOriginFilter
[tradeCompliance]
    cataloguePath = etc/trade-compliance.config
    reloadInterval = 60s
    enableSubnetPolicy = false
    # Optional additional server network. Loopback is trusted by default.
    # trustedLocal = 198.51.100.8/32
```

On direct HTTP listeners the peer is the connection address. For a proxy
listener, restrict connections to the trusted ingress and configure it to
replace incoming forwarding headers. The HTTP bridge uses the client
address resolved by Gerrit's servlet container. SSH connections use the
transport peer.

## Site catalogue

Use a UTF-8 Git config file. For example:

```ini
[profile "3E002"]
    access = 192.0.2.0/24 READ
    access = 192.0.2.128/25 WRITE
    allowGroup = global:Registered-Users
    groupDefault = no
[notification "3E002"]
    email = DENY
    slack = METADATA_ONLY
    webhook = FULL https://backup.example.org/events
```

Within a profile the longest matching prefix wins. An unmatched remote
address has no access. A matching deny group takes precedence over every
allow group. If either list is populated, specify the unmatched default
explicitly. Profiles without group rules allow any subject through the
group check. Every effective classification must permit an operation.
Relative catalogue paths are resolved against `$site`; absolute paths are
accepted. Polling intervals shorter than one second are raised to one
second. Local origin trust applies to the resolved client, never the proxy
peer in place of a forwarded client. Local trust does not bypass group rules.

Notification levels are `DENY`, `METADATA_ONLY` and `FULL`. Missing email
rules deny mail, and `METADATA_ONLY` email is suppressed. Missing Slack and
webhook rules allow metadata only. Webhook grants match one normalized
HTTP(S) URL including its path and query; they do not authorize other paths
or destinations. Consumers must capture each decision and its destination
before enqueue and disable redirects for policy-controlled sends.

The daemon publishes complete snapshots and keeps the last valid snapshot
if a replacement fails. Publish replacements atomically with a later
modification time. A classified project with no usable profile is hidden.
Unknown effective classifications and unreadable project hierarchies deny
access and disclosure; a verified empty classification set remains subject
to ordinary Gerrit permissions. On startup without a valid catalogue,
classified access and disclosure fail closed.

For Gerrit 3.14.5, the module can reuse the internal `projects` in-memory
cache to avoid repeatedly creating project-state wrappers. This shortcut is
used only with the exact stock `ProjectCacheImpl`, expected typed cache
binding, and project-state factory binding; otherwise the module uses the
public `ProjectCache` interface.
When porting to another Gerrit version, check the internal binding's name,
type and lifecycle. A selected cache lookup failure denies the decision.

The reference port's `profile.disclosure` field is not accepted. Migrate it
to explicit channel and webhook grants, using a separate catalogue path
during a mixed-version rollout. Preserve existing Trade Compliance capability
grants when migrating to the namespaced `tcauth-tradeCompliance` grant;
the legacy core capability is recognized when provided by the server.
Stock Gerrit has no legacy capability enum, so migrate its All-Projects
`refs/meta/config:project.config` before relying on the new module:

1. Back up and check out `refs/meta/config` of All-Projects. Run
   `python3 tools/migrate-trade-compliance.py project.config` in that checkout.
2. Review the diff and verify that every legacy grant, deny, and group appears
   unchanged under `tcauth-tradeCompliance`. The helper refuses an existing
   namespaced capability to avoid overwriting a conflicting policy and retains
   the legacy rules for mixed-version operation.
3. Commit and submit the reviewed configuration using the site's normal
   All-Projects administration process. Before removing any legacy rules,
   verify representative granted and denied accounts on every new node.

The helper edits only the supplied local file; it does not update Gerrit or
perform account membership checks. Keep the matching `groups` file and its
group UUID mappings in the All-Projects configuration.

## Project configuration

In `refs/meta/config:project.config`, assign one value per classification:

```ini
[plugin "trade-compliance"]
    classification = 3E002
```

Each project inherits its parent's effective set. At each level,
`removeInheritedClassification` removes an inherited value before local
assignments are added. An empty effective set is unclassified.

## Optional subnet policy

Set `tradeCompliance.enableSubnetPolicy` to enable the separate
`$site/etc/access-ipsubnet.config` site rules and the inherited
`[plugin "access-ipsubnet"]` project settings. Both subnet policy and the
classification policy must permit access. Use `gerrit reload-config`
after changing the compatibility site file.

In the site file, use repeated `allowedSubnet` and `blockedSubnet` keys
under `[global]` or `[project "<name>"]`. Global and named-project lists
are combined. A matching block denies the request. If the allow list is
nonempty, the client must also match an allow entry. A missing initial
site file permits project-only configuration. An unreadable or invalid
replacement retains the last valid site policy.

In project.config, the inherited `[plugin "access-ipsubnet"]` section
accepts `enabled`, `mode`, `allowedSubnet` and `blockedSubnet`. Project
rules default to disabled. With `mode = LOG_ONLY`, a project rule that
would deny access emits an informational diagnostic. Site rules and
classification profiles still enforce their decisions.
