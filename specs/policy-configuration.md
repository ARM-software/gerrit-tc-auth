# Policy configuration and evaluation for Gerrit 3.14.5

This file is mostly AI generated and for consumption by AI.

This is the proposed implementation contract for [tcauth](top-level.md). Project classification keys, CIDR rules and replication approvals follow the 3.14.5 port. The group keys, channel-specific grants and subnet feature switch below are proposed module interfaces. Examples use documentation addresses and illustrative approvals.

## Files and authority

| Location | Contents | Reader and refresh |
|---|---|---|
| `$site/etc/gerrit.config` | Module installation, catalogue path, polling interval, local-origin settings and optional features | Read at daemon startup. Restart after changing these settings. |
| `$site/etc/trade-compliance.config` by default | ECCN profiles, network and group rules, SSH key comment policy, email/Slack grants, webhook endpoint rules | Module loads at startup, then polls for a newer modification time. Requests use the published in-memory snapshot. |
| Each project's `refs/meta/config:project.config` | Classification assignments and inherited removals | Read through Gerrit's project cache when resolving effective policy. Ancestor config changes and reparenting affect descendants. |
| `$site/etc/replication-trade-compliance.config` | Approved backup destinations by classification | Replication plugin reloads on modification-time change and consults approvals at scheduling and execution. |
| `$site/etc/access-ipsubnet.config` and the project's optional subnet stanza | Independent subnet rules, only when the site opts in | Optional compatibility provider loads site rules at startup and on `gerrit reload-config`. Project rules follow Gerrit's project cache. |

Site configuration files are managed by site administrators and readable by the Gerrit service. The Trade Compliance capability governs project classification edits. It grants no filesystem write access. Each node loads its own files. Distributing them across nodes is a deployment responsibility.

## Site settings

```ini
[tradeCompliance]
    cataloguePath = etc/trade-compliance.config
    reloadInterval = 60s
    enableSubnetPolicy = false
```

Resolve a relative `cataloguePath` against `$site`; accept absolute paths. The example shows the defaults. Use a Gerrit duration with a minimum polling interval of one second. Optional repeated `trustedLocal = <CIDR>` entries identify explicitly trusted local networks. Loopback is local by default. Apply local trust only to the resolved origin. A trusted proxy's own address must never confer local trust on a forwarded client. Direct HTTP and SSH use the transport peer. Proxy HTTP uses Gerrit's resolved client address behind an ingress that replaces untrusted forwarding headers.

Install the module JAR in `$site/lib` and register its system module with `gerrit.installModule`, its HTTP peer bridge with `httpd.filterClass`, and its offline module with `gerrit.installBatchModule`. Offline commands load the catalogue once and use explicit internal scope. Do not infer internal scope from a missing peer.

## Central catalogue format

Use UTF-8 Git configuration syntax. Section and key names follow Git case rules. Quoted subsection identifiers and group UUIDs are case-sensitive. Keys marked repeatable take one value per occurrence. Within the catalogue reject unknown sections or keys, repeated scalar values, empty IDs and invalid enum values. Reserve `none` in any case. An empty effective classification set represents an unclassified project.

```ini
[profile "3E001 (US)"]
    access = 192.0.2.0/24 READ
    access = 192.0.2.128/25 WRITE
    access = 2001:db8:1::/48 READ
    allowGroup = global:Registered-Users
    denyGroup = 0123456789abcdef0123456789abcdef01234567
    groupDefault = no

[profile "3E002"]
    access = 192.0.2.0/24 READ
    allowSshKeyComments = false

[notification "3E001 (US)"]
    email = FULL
    slack = METADATA_ONLY
    webhook = FULL https://example.org/events

[notification "3E002"]
    email = DENY
    webhook = DENY https://example.org/events
```

| Key | Cardinality and semantics |
|---|---|
| `profile.access` | One or more per profile. Each value is a literal IPv4/IPv6 CIDR, whitespace, then `NONE`, `READ` or `WRITE`. Mask host bits and reject duplicate normalised prefixes. Longest matching prefix wins within each profile. No match gives `NONE`. |
| `profile.allowSshKeyComments` | Optional boolean, default `true`. When `false`, replace the comment on new keys submitted from any subnet this profile allows to read. |
| `profile.allowGroup`, `profile.denyGroup` | Optional, repeatable. Values are Gerrit group UUIDs, including backend IDs such as `global:Registered-Users`. Treat each list as a set. An ID in both sets is denied. Use Gerrit's effective membership, including nested groups. |
| `profile.groupDefault` | Exactly one `yes` or `no` when either set is populated. Evaluate deny match, then allow match, then default. Both sets absent means allow. Reject a default of `no` with empty sets as contradictory. A required membership lookup failure denies the subject. |
| `notification.email`, `notification.slack` | Optional scalars for the named profile. Values are `FULL`, `METADATA_ONLY` or `DENY`. Missing email defaults to `DENY`. Email also suppresses `METADATA_ONLY` until a safe metadata template exists. Missing Slack defaults to `METADATA_ONLY`. |
| `notification.webhook` | Optional, repeatable. Split once at whitespace into disclosure level and absolute URL. Exactly one rule per normalised endpoint per profile. An unmatched endpoint defaults to `METADATA_ONLY`. Use `DENY` to suppress delivery entirely. |

Each notification subsection must reference an existing profile, even when a profile has no groups. A profile can omit its entire notification section. Treat levels as ordered from most to least restrictive: `DENY`, `METADATA_ONLY`, `FULL`. Each channel or URL is evaluated independently across **all** effective profiles. Confirmed unclassified projects use ordinary notification behaviour. An indeterminate classification or unavailable catalogue for a classified project yields `DENY`.

Match webhook rules against the URL actually used by the HTTP client. Accept absolute HTTP(S) URLs with a host, reject userinfo and fragments, lowercase scheme and host, remove the default port and treat an empty path as `/`. Compare the remaining encoded path and query exactly, including query order. Reject dot segments and ambiguous URLs rather than treating different paths as equivalent. No host suffix, prefix or wildcard matching. Disable automatic redirects for policy-controlled sends. Credentials belong in plugin delivery configuration.

**Upgrade from the reference port.** Its required `profile.disclosure = NORMAL | METADATA_ONLY` field was shared across channels. For the module format, remove that field when deploying the new catalogue. For `METADATA_ONLY`, the new channel defaults reproduce suppressed email and redacted Slack/webhooks. For `NORMAL`, explicitly list approved full channels and individual full webhook URLs. An unconverted catalogue containing the old field fails validation. Stage a separate catalogue path for a mixed-version rollout so old and new binaries each consume their own format.

## Project assignments and changes

In the project's `refs/meta/config:project.config`:

```ini
[plugin "trade-compliance"]
    removeInheritedClassification = 3E991
    classification = 3E001 (US)
    classification = 3E002
```

Start with an empty set at the root. Walk from `All-Projects` to the target, using each project's **local** values. At each level remove the repeatable `removeInheritedClassification` entries, then add the repeatable `classification` entries. The example removes inherited `3E991` and adds two independently enforced profiles. Omission inherits the parent's set. An unknown effective ID or unreadable hierarchy is an indeterminate decision, never an empty set.

Validate edits against old and proposed config. Changing either assignment key requires an administrator or Trade Compliance capability holder plus the applicable origin, group and ordinary permissions. Validate direct updates, uploads for review and submission with the current actor and authority. Include changes of parent that alter effective classification in this protection. Ordinary owners cannot override profile rules in project config. Invalidate derived project decisions when any ancestor or its parent changes.

## Loading, publication and failures

Parse the whole catalogue into an immutable snapshot with a generation ID. Validate it before atomic publication. Each operation evaluates all its profiles and notification rules against one generation. No filesystem or external policy database lookup occurs in the per-request catalogue evaluation. Deploy replacements by atomic rename with an mtime newer than the previous attempt. Equal or older mtimes leave the snapshot unchanged. A missing, unreadable or invalid replacement retains the last successful snapshot and logs a reload error. Without a valid initial snapshot, deny classified or indeterminate access, disclosure and transfers. A verified empty classification set still follows normal Gerrit behaviour.

Group membership comes from Gerrit's group backend at authorisation time. When a required ID cannot be resolved or membership is indeterminate, fail closed. Do not cache combined results by project/IP alone. Request-local reuse must distinguish origin, permission subject, effective classification and policy generation. Longer-lived caching would also need to track group-membership and ancestor changes.

## Consultation points

| Operation | When and what to evaluate |
|---|---|
| `RepositoryOriginAccess.forCurrentRequest(project)` | At the access check, resolve the effective classifications and the current origin. For external clients, take the most restrictive profile result. Missing or unusable origin denies classified access. Trusted local or explicitly scoped internal work can satisfy the origin constraint. |
| `RepositoryPolicyAccess.forCurrentRequest(project[, user])` | Use the same origin. For the request user or supplied permission subject, require group eligibility for every effective profile. Return `NONE` on any denial, otherwise the origin level. Require the normal operation-specific Gerrit ACLs and project state separately. A local origin does not exempt a user from group eligibility. |
| User reads and writes | Apply the combined result to project/ref/change checks, listings and ref filtering, and before plugin mutations. For project creation evaluate the prospective parent. `READ` permits no mutations in v1, including config or reviewer-filter edits. Propagate cancellation rather than treating it as policy data. |
| SSH stream and audit retrieval | Capture the subscriber origin at registration. At delivery check that origin and the subscriber's current groups and project, branch and change ACLs. For events-log capture classification tags before enqueue, then check current reader visibility at retrieval. |
| Email, Slack and webhooks | At creation, before enqueue, capture the disclosure decision, generation and, for each webhook, exact destination. Suppress `DENY`; project approved metadata before queueing a restricted plugin payload. Preserve field shapes and discard disallowed free text. Bind retries to the captured result and endpoint. New notifications consult current policy. |
| Replication | Consult current effective classifications and backup approvals before persistence/scheduling and again against the actual destination immediately before transport. Re-evaluate retries, recovered tasks, failover, remote creation and HEAD updates. Remote deletion cleanup may proceed after source deletion. |
| Git-backed public broadcast | At publish and retrieval, including cache hits, require the broadcast source project to be currently and demonstrably unclassified. |

## SSH public key registration

The proposed core hook applies to user-submitted keys in the shared account key write path. Both `AddSshKey` and `CreateAccount` use `VersionedAuthorizedKeys`, including through the SSH commands `set-account` and `create-account`. Keep the ECCN catalogue in the module. Core exposes a decision to preserve the comment or supply a replacement, with preservation as the default when no provider is installed.

1. Retain the branch's existing validation and duplicate semantics. Gerrit 3.14.5 compares the trimmed submitted key line, including the comment. Mainline compares the algorithm and encoded key. If Gerrit would return an existing entry, return it untouched. Internal repair of an already stored key is outside this registration hook.
2. For a new entry, evaluate one published catalogue snapshot using the resolved request IP. For each profile with `allowSshKeyComments = false`, evaluate its existing `access` CIDRs independently. Any `READ` or `WRITE` match requires replacement. A more-specific `NONE` or no match excludes only that profile. A known address with no triggering profile keeps the submitted comment. This evaluation needs neither a repository lookup nor a user eligibility check.
3. When replacement is required, rebuild the validated key line with the same algorithm and encoded key and the single comment `<remote-user>@<remote-ip>`. Discard the whole original suffix, including any spaces and trailing words. Use the submitting actor's username even when acting on another account, and the same numeric client address used for the policy decision. Preserve the key's other attributes, including expiry where supported. Write only the resulting entry to `All-Users`. Reads, notifications and subsequent policy changes require no further transformation.

Use the last valid snapshot on reload failure. If the module cannot establish the policy decision or construct a required replacement from a verified actor and address, fail the key addition before writing the key.

With the example catalogue, an admin named `alice` adding a key for `bob` from `192.0.2.130` stores `alice@192.0.2.130` because the subnet can read `3E002`. Test this over direct SSH and trusted forwarded HTTP, for existing-account and initial-key registration. Verify the stored key, API response and add/remove mail omit every word of a supplied multiword comment and retain the same key fingerprint. Cover a write grant, a more-specific denial, overlapping profiles, omitted settings, and a duplicate that leaves the existing entry and expiry intact.

## Git service audit

Identify the service at the transport entry point before checking project visibility. For smart HTTP, use the routed `info/refs` discovery request and its service parameter, or the routed pack-service POST. For SSH, use Gerrit's parsed Git command and repository argument. Map `git-upload-pack` to required access `READ` and `git-receive-pack` to `WRITE`. Discovery and POST are separate HTTP requests.

Carry the compliance reason from permission evaluation to the point where it determines the service outcome. Emit one `WARN` with outcome `policy_denied` per refused HTTP request or SSH command, even if Gerrit made several checks. Handle early project hiding as well as pack-service refusal. A generic permission test, a filtered ref, a probe from a plugin, or an HTTP status or SSH exit code alone cannot establish a compliance refusal. Keep client errors and repository hiding consistent with normal Gerrit behaviour on both transports.

Record the request or trace ID, transport, service, project, account ID or anonymous identity, resolved client IP, required and effective access, decision reason, relevant classification(s) and catalogue generation. Mark unavailable fields explicitly. Use the restricted application log and omit repository content, credentials and raw request arguments.

A permitted policy decision may emit `policy_allowed` at `DEBUG`, optionally at `INFO` for sites that want routine traffic visible. It describes admission only; transfer completion is a separate outcome. Emit `ERROR` once on transition into an enforcement failure such as startup without a usable catalogue. A refused request still receives its own `WARN`.

Verify on both transports that a fetch hidden at project lookup and a push refused from a read-only origin each produce exactly one denial per service request. Cover group denial, HTTP discovery and repeated permission checks. Verify that an ACL-only failure and an API capability probe produce zero Git compliance warnings, and that a later transfer failure cannot be reported as a successful transfer by the policy logger.

## Separate destination and subnet files

Replication retains the plugin's site-file format, separate from `replication.config` which selects remotes. The plugin checks this file's mtime for changes, retains its last good approval set on parse failure, and denies classified transfers before the first successful load.

```ini
[classification "3E002"]
    destinationHost = backup.example.org
    destinationCidr = 2001:db8:2::/48
    destinationPath = /srv/backup/example.git
[classification "EAR99"]
    unrestricted = true
```

The three destination keys are repeatable alternatives within one classification. Match the exact host identity case-insensitively, a **literal** URL address against the CIDR, or an exact normalised absolute local file path without symlink traversal. Every effective classification must approve. Missing profiles deny. Only when all are explicitly unrestricted does normal unrestricted transport apply. Preserve the replication plugin's SSH, HTTPS redirect and local-path safeguards. A webhook grant never authorises replication.

The proposed `tradeCompliance.enableSubnetPolicy` switch defaults to false. When off, ignore both the optional subnet file and project subnet settings. When enabled, use the separate compatibility provider's Git-config schema. In `etc/access-ipsubnet.config`, `[global]` and `[project "<project-name>"]` accept repeated `allowedSubnet` and `blockedSubnet` CIDRs. Union their respective lists for the named project. In project.config, `[plugin "access-ipsubnet"]` accepts inherited `enabled` (default false), `mode` (`ENFORCE` or `LOG_ONLY`) and the same CIDR list keys. Evaluate global blocks first, then any nonempty global allow list, then the enabled project policy with block precedence. Project log-only mode affects only project rules. Refresh the compatibility site file on `gerrit reload-config`, retaining the last good snapshot on failed reload. Apply the more restrictive of this provider and trade compliance. An IP-only installation can use the provider with no classified projects.

## Acceptance examples

1. With the two example assignments, a registered user outside the deny group at `192.0.2.130` gets origin `READ`: the first profile yields `WRITE`, the second `READ`. A member of the deny group at the same address still gets origin `READ` but combined `NONE`.
2. The same two profiles suppress email, redact Slack, and suppress the webhook to `https://example.org/events`. A project carrying only `3E001 (US)` may send full content to that exact URL. A different path gets metadata only.
3. Replace the catalogue with a newer malformed file during a queued send. The old snapshot remains usable. After a valid replacement, newly created messages use the replacement while retries of the old message retain its captured result.
4. Remove backup approval between queueing and execution. The worker must not open the transport. Reparent a project after warming a child lookup and verify the next access check sees its new effective classifications.
