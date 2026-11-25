# Origin-based repository access for Gerrit 3.14.5

## Trade compliance rules brief

The reason for this is allowing the gerrit VCS to become compliant with various export regulations, specifically tighter technology restrictions such as ECCN 3E002.

These block people based on access location and/or nationality (or other PII related criteria) from access to particular data - in gerrit's case to particular repositories.

Most of the personal criteria is handled by means of group membership checks. This module is about enforcing access restrictions. As this is largely meant for internal network (e.g. corporate intranet) segregation, it does not attempt to deal with VPN or people accessing via e.g. tunnelled ssh. Those threats need to be mitigated (as best as possible) separately.

The two points that stand out for the more extreme classifications are:
- There *must* be *technical* measures to ensure export violations do not occur.
- You *must not* trust your own employees.

the second one is often the biggest cultural clash for any organisation.

For the purposes of Gerrit as a system, a certain amount of trust *must* be given to gerrit system admins - i.e. those who can get a shell onto the gerrit host machine/VM/containers and whose who have the administer server capability.

The general expectation is these are (1) very few in number and (2) have been vetted by a trade compliance group. This second would be expected to do nationality checks and any other checks against PII data that is required based on the highest classification of export controls that would be applicable to any data stored on the server.

## Purpose and scope

`tcauth` is a proposed site-installed **authorisation** module. It restricts what a request may do to a repository based on its network origin. Authentication and Gerrit's user, group, project, ref and change permissions continue to apply. See [Arm deployment specifics](top-level-arm-specifics.md) for the reference port and local integrations.

The high level assumption is:
- Each repository in gerrit can have a tag which details the ECCN(s) that cover the data within it
- The system has access to a "policy mapping" which states which CIDRS within the corporate network are _capable__ of securely holding data of a given ECCN without risk of leakage.

The second part does not necessarily mean strictly geographic information, as internal enclaves may exist with limited access (e.g. by VDI or secure labs) which can be notionally considered compliant.

A request to read data is only allowed if the environment is capable of holding data at that classification level.

Whilst in theory an environment that cannot hold data of a given classification could *push* data to a repo containing a classification it cannot hold, in practice this serves little purpose in a git-based system.
- The client is expected to be able to read refs in the repository in order to compare object lists
- Since commits are ultimately diffs, unless starting from the empty repository, the client would need to already hold the export controlled data (which would be a violation) in order to build on it and produce a new commit.


## Repository read/write status

Expose one policy-neutral query, conceptually `RepositoryOriginAccess.forCurrentRequest(project)`. The result describes the maximum access permitted by the origin alone. It is safe for a plugin to use it as an additional restriction. A positive result never authorises an operation on its own.

| Result | Readable | Writable | Effect |
|---|---|---|---|
| `NONE` | No | No | Hide the repository and its contents from this request. |
| `READ` | Yes | No | Permit otherwise authorised reads. Deny mutations, including pushes, reviews and configuration edits. |
| `WRITE` | Yes | Yes | Apply ordinary Gerrit checks to both reads and mutations. |

The query uses the originating request even when Gerrit evaluates another account's permissions. It does not consult the caller's ACLs or the project's native read-only state. For example, a native read-only project may return `WRITE` for an office IP while Gerrit still rejects a push. Every caller must also respect the project state and the ordinary checks for its operation.


## Initial module

The [policy configuration specification](policy-configuration.md) defines file locations, keys, defaults, reload behaviour and consultation points.

- **Integration.** Install the JAR in the site library and bind a `PermissionBackend` wrapper through `gerrit.installModule`. Delegate ACL decisions to Gerrit. Enforce the origin limit on project, ref and change checks, including impersonation, absent users, proposed changes, ref filtering and bulk/conditional checks. Cover HTTP and SSH Git, REST, searches, listings and Gitiles. Direct repository access inside a plugin needs a check at the plugin operation.
- **Origin.** Use the socket peer for direct SSH and direct HTTP. Accept the client address derived from `X-Forwarded-For` only on a proxy listener isolated to trusted proxies that sanitise the header. Include anonymous HTTP. Give approved server maintenance and offline batch work explicit scopes. A missing peer, a plugin identity or dispatch to a worker thread does not establish local trust.
- **Classification.** Preserve inherited `classification` and `removeInheritedClassification` in `refs/meta/config:project.config`. Use the site-managed catalogue at a configurable path. Reload newer files periodically into a validated snapshot and retain the last good snapshot on reload failure. Within each profile, the longest matching IPv4 or IPv6 prefix determines access. Across profiles, the most restrictive result wins. For classified projects, an unknown profile, unavailable origin or catalogue, or unmatched address yields `NONE`. A confirmed unclassified project adds no classification restriction.
- **Administration.** Only administrators and holders of the Trade Compliance capability may change classification assignments or removals. Capability holders still need the usual project access, and the origin constraint applies to administrators too. Use a module/plugin capability and commit, ref-operation and merge validators. Verify direct config updates, review upload and submission independently, including revocation of authority before submit. Preserve existing grants during migration to a namespaced capability.
- **Optional subnet policy.** Reserve a separate site-admin opt-in for `access-ipsubnet`-style rules. A project cannot enable the feature while the site switch is off. If implemented, support its global rules and separately enabled inherited project rules, block precedence and project log-only mode in a distinct evaluator. With both policies active, take the more restrictive result. No project setting, permissive default or log-only decision may relax classification controls. IP-only sites should be able to use subnet rules without an ECCN catalogue or disclosure plugins.

### Optional group rules per ECCN

The same module evaluates group eligibility independently of origin access. Each ECCN profile in the site-managed catalogue may specify allow groups, deny groups, or both. Reference groups by Gerrit group UUID and use Gerrit's effective membership for the user whose access is being checked. This includes nested groups and built-in groups such as *Registered Users*. For user-scoped event delivery, evaluate the subscriber.

| Condition for one effective ECCN, in evaluation order | Group decision |
|---|---|
| Both lists are empty or absent | Allow. Existing profiles impose no group restriction. |
| Member of any deny group | Deny, including when the user also belongs to an allow group. |
| Member of any allow group | Allow. |
| Member of neither set | Apply the profile's explicit unmatched-user default, `yes` or `no`. |

Require an explicit default whenever either list is populated. Reject a catalogue update that omits it. If a membership lookup needed for the decision fails, deny access for that profile. Only a completed non-match qualifies for the unmatched-user default.

Access requires a group allow for **every effective ECCN**, including inherited classifications. A single denial hides the repository from that user and prevents both reads and writes. Project ACLs, ownership, the Trade Compliance capability and administrator status cannot override it. When all group checks pass, the requested operation must still satisfy origin access, project state and ordinary Gerrit permissions.

### Combined repository policy access

`RepositoryOriginAccess.forCurrentRequest(project)` reports origin alone. The permission backend and plugins authorising direct repository access use the combined query:

| Query | Permission subject and origin |
|---|---|
| `RepositoryPolicyAccess.forCurrentRequest(project)` | Usual call for plugin endpoints. Resolve both the user and origin from the current request. |
| `RepositoryPolicyAccess.forCurrentRequest(project, user)` | Use the supplied user for group membership and the current request for its origin. Use this form when Gerrit has selected an explicit permission subject, including during impersonation. |

Both forms return the origin result (`NONE`, `READ` or `WRITE`) if the user passes every effective ECCN's group rules. A group denial or a required membership lookup failure returns `NONE`. The result is an upper bound. Callers must still enforce Gerrit's ACLs and native project state for the operation.

For asynchronous event delivery, restore the subscriber's captured origin before evaluating the subscriber. Supplying a user never changes the origin. Restrict these queries to Gerrit and trusted plugins to avoid exposing account eligibility. Any cached combined result must distinguish permission subjects as well as projects and origins and respect changes to effective membership and policy.

### Git access logging

When compliance policy causes Gerrit to refuse a recognisable Git fetch, clone or push request over HTTP or SSH, emit one structured `WARN` record in the restricted server log. Include refusals during service discovery or project visibility checks. Preserve hidden-project responses to clients. API permission probes and ordinary ACL refusals do not qualify as Git compliance denials. See the [Git audit contract](policy-configuration.md#git-service-audit).

## Future structured ACL edits

Version one denies **all** mutations from a `READ` origin. A future exception could allow an otherwise authorised administrator of project access to add or remove existing, resolved principals on an existing ref pattern, or add a known permission such as Read or Owner to that pattern. Gerrit's ACL representation should determine which principal types can be expressed.

Keep the generic origin result at `READ`. Authorise the specific operation through a typed ACL-edit validator at the access-update boundary. Compare the complete proposed change with the stored ACL, allow only enumerated operations and canonical IDs, and apply ordinary Gerrit authority and project-state checks. Reject new or renamed ref patterns, arbitrary text, reviewer filters and mixed or unrelated changes. A raw `refs/meta/config` push cannot obtain this exception. `NONE` offers no ACL-edit exception.

## Boundaries requiring integration beyond the permission backend

The following names describe proposed interfaces, not existing Gerrit APIs.

| Behaviour required for parity | Integration point |
|---|---|
| Suppress restricted change email using the disclosure decision at notification creation, including queued mail. | Add a project-aware notification policy hook to core at creation, **before enqueue**. Carry its immutable decision into the send job and honour it before rendering or delivery. A validator invoked after rendering cannot reconstruct the earlier decision. |
| Deliver SSH events according to the subscriber's origin and current project, branch and change visibility. | Capture a subscriber-origin value at registration in `StreamEvents` and expose it through `UserScopedEventListener` to `EventBroker` at dispatch. A replacement dispatcher can perform visibility checks once it has this context. Preserve private-change and missing/deleted-change handling. |
| Preserve origin across other asynchronous request continuations, while allowing specific server work. | Where existing request scoping is insufficient, expose a transport-neutral origin on core `RequestContext` with explicit capture and restoration at executor boundaries. Keep trusted autonomous work distinct from work submitted by a remote caller. |
| Make repository access limits available to operations outside `PermissionBackend`. | Publish the origin-only and combined queries in the shared site-library API. If adopted upstream, place the interfaces beside Gerrit's permission APIs. Verify lower-level permission paths before retiring their existing checks. |
| Prevent repository or review content leaving through plugin-owned channels. | Expose project classification and disclosure decisions separately from origin access. Apply them at each channel's enqueue, publish or transfer boundary. An authorised reader's IP does not authorise a Slack channel, webhook or backup destination. These plugin-owned decisions need no general core payload filter. |

## Outbound notification policy

Keep disclosure rules in the site-wide trade-compliance catalogue, in a section separate from client CIDRs. Each ECCN profile specifies independent permissions for email, Slack and generic webhooks. Granting full email for a profile gives no permission to send full Slack messages or webhook payloads. Site policy controls these grants. Plugin and project settings may select recipients, configure credentials and further limit delivery.

Consumers call a shared service with the project, channel and, for webhooks, the final configured destination URL. The service resolves effective classifications and returns `FULL`, `METADATA_ONLY` or `DENY`. Every effective profile must permit the requested disclosure. An unknown classification or unavailable policy yields `DENY`. A confirmed unclassified project uses ordinary notification behaviour. For classified projects, full content requires an explicit grant for that channel. If no grant is present, suppress email and limit Slack and webhooks to approved metadata. An explicit deny suppresses the entire notification.

| Channel | Scope of approval | Consumer behaviour |
|---|---|---|
| Email | Site policy lists the ECCNs permitted unfiltered change email. | Capture the decision before enqueue. Send ordinary mail only for `FULL`; suppress the message otherwise. |
| Slack | A separate site policy lists the ECCNs permitted unfiltered Slack messages. | Apply the decision before building the queued payload. Keep Slack credentials and delivery configuration in the plugin. |
| Generic webhooks | Site policy maps each approved full destination URL to ECCN-specific disclosure levels. | Evaluate each resolved URL separately before enqueue. Bind the decision and payload to that URL on retries. Disable redirects or evaluate a redirected destination separately before forwarding any payload. |

For example, the site could approve full webhooks to `https://somewhere-3e001-safe.com/events` for `3E001 (US)` and explicitly deny that URL for `3E002`. A project carrying both classifications sends nothing there. Approval of that endpoint does not cover a different path on the same host. Compare the complete resolved URL, including scheme, authority, path and query, under consistent normalisation.

Capture the policy decision at notification creation. New notifications pick up policy changes. Retries cannot increase the captured disclosure level. For metadata-only Slack and webhook payloads, preserve field shapes and expose only approved metadata such as IDs, filenames and counts. Exclude diffs, file content, commit text and review comments. Restricted internal logs may retain richer data.

## Affected plugins on 3.14.5

| Plugin | Required work |
|---|---|
| delete-project, reviewers | Require combined policy `WRITE` before deletion or reviewer configuration changes, in addition to existing authority checks. Reviewer filters accept arbitrary text. |
| events-log | Capture classifications before enqueue, tag internal records, and check current project/ref/change visibility on retrieval. |
| slack-integration, webhooks | Request the channel decision before queueing, separately for each webhook URL. Suppress denied deliveries and preserve the selected payload through retry. |
| replication | Require destination approval for every effective classification. Recheck before transfer, including recovery and failover. Scope worker access explicitly and preserve remote deletion cleanup. |
| messageoftheday | Recheck that the Git-backed broadcast source is effectively unclassified, including when serving cached HTML. |
| gitiles | Adapt access tests to module installation and verify existing permission checks. |
| go-import, reviewnotes | Keep project visibility filtering and the administrator-only review-notes command respectively. Neither requires a new origin API dependency for its existing behaviour. |

## Acceptance

Run the 3.14.5 access cases against the base server with the module installed. Exercise SSH, direct HTTP, trusted forwarded HTTP and anonymous requests from denied, read-only and writable ranges. Cross these with ordinary ACL denial and native project read-only state. Verify hidden listings, ref filtering, fetch, push, review and config mutations, classification inheritance and all classification update paths. Verify disabled optional subnet settings have no effect.

For group policy, verify empty lists, allow-only and deny-only lists, both unmatched defaults, overlapping membership, nested and built-in groups, and lookup failure. Give two users the same IP and project ACLs but different group eligibility. Both must receive the same origin status while only the eligible user can see the repository. Include an inherited ECCN that denies an otherwise eligible administrator, an eligible user blocked by a ref ACL, and an eligible user attempting to write from a read-only origin.

Verify that both combined queries agree when passed the current user. With the request origin fixed, switch the explicit subject between an eligible and an ineligible user and verify that only group eligibility changes. For event delivery, give the publisher and subscriber different origins and verify that the subscriber's origin and membership determine visibility.

Claim full export-control parity only after exercising the consumer integrations as well: change classification in both directions while email is queued, connect simultaneous event subscribers from different origins, check notification payloads for content, reclassify a cached broadcast source and revoke backup approval while replication is pending.

For outbound policy, exercise the same event with full email, metadata-only Slack, one approved full webhook URL and a second denied URL. Verify that a second, more restrictive ECCN wins, that a different path does not inherit full approval, and that retries and redirects cannot disclose the full payload to an unapproved destination.
