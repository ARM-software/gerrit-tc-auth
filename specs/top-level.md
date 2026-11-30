# Origin-based repository access for Gerrit 3.14.5

## Trade compliance rules brief

The reason for this is allowing the gerrit VCS to become compliant with various export regulations, specifically tighter technology restrictions such as ECCN 3E002.

These block people based on access location and/or nationality (or other PII related criteria) from access to particular data - in gerrit's case to particular repositories.

The two points from bis.gov which stand out for the more extreme classifications are:
- There *must* be *technical* measures to ensure export violations do not occur.
- You *must not* trust your own employees.

the second one is often the biggest cultural clash for any organisation.

For the purposes of Gerrit as a system, a certain amount of trust *must* be given to gerrit system admins - i.e. those who can get a shell onto the gerrit host machine/VM/containers and whose who have the administer server capability.

The general expectation is these are (1) very few in number and (2) have been vetted by a trade compliance group. This second would be expected to do nationality checks and any other checks against PII data that is required based on the highest classification of export controls that would be applicable to any data stored on the server.

## Purpose and scope

`tcauth` is a proposed site-installed **authorisation** module. It restricts what a request may do to a repository based on its network origin and group membership of the connecting user.

It is _purely additive__ to any existing Authentication and Gerrit's user, group, project, ref and change permissions. See [Arm deployment specifics](top-level-arm-specifics.md) for the reference port and local integrations.

* Personal criteria is handled by means of group membership checks.
* Location is done by means of IP addresses of clients.

If groups are used, it is advised not to create groups which are e.g. `<Country> Nationals` due to PII concerns and instead have preferably hidden groups that are called e.g. `<ECCN>_vetted`.

Group (individual) membership is always about blocking READ access to a given repository.

Location covers no-access vs read vs write.

As this is largely meant for internal network (e.g. corporate intranet) segregation, it does not attempt to deal with VPN or people accessing via e.g. tunnelled ssh. Those threats need to be mitigated (as best as possible) separately.


High level implementation:
- Each repository in gerrit can have a tag which details the ECCN(s) that cover the data within it
- The system has access to a "policy mapping" which states:
  - which CIDRS within the corporate network are _capable_ of securely holding data of a given ECCN without risk of leakage.
  - Which named groups are allowed (and/or denied) Read access to that ECCN.

The second part does not necessarily mean strictly geographic information, as internal enclaves may exist with limited access (e.g. by VDI or secure labs) which can be notionally considered compliant.

A request to read data is only allowed if the environment is capable of holding data at that classification level **and** (if configured) the user associated with the request is (not) in given groups.

Whilst in theory an environment that cannot hold data of a given classification could *push* data to a repo containing a classification it cannot hold, in practice this serves little purpose in a git-based system.
- The client is expected to be able to read refs in the repository in order to compare object lists
- Since commits are ultimately diffs, unless starting from the empty repository, the client would need to already hold the export controlled data (which would be a violation) in order to build on it and produce a new commit.


## Repository location-based read/write status specifics

This module attempts to expose a policy-neutral *location** check query, conceptually `RepositoryOriginAccess.forCurrentRequest(project)`. The result describes the maximum access permitted by the origin alone.

It is safe for a plugin to use it as an additional restriction check. However, a positive result never authorises an operation on its own. A plugin should still do normal ACL checks where appropriate.

| Result | Readable | Writable | Effect |
|---|---|---|---|
| `NONE` | No | No | Hide the repository and its contents from this request. |
| `READ` | Yes | No | Permit otherwise authorised reads. Deny mutations, including pushes, reviews and configuration edits. |
| `WRITE` | Yes | Yes | Apply ordinary Gerrit checks to both reads and mutations. |

The query uses the originating request even when Gerrit evaluates another account's permissions. It does not consult the caller's ACLs or the project's native read-only state.

For example, a native read-only project may return `WRITE` for an office IP while Gerrit still rejects a push. Every caller must also respect the project state and the ordinary checks for its operation.

## SSH public key comments

Gerrit stores ssh public keys and allows users to specify them when creating keys. Ideally this would be removed completely, but they can be useful for audit purposes.

This module aims to stop people pushing keys from locations that are allowed to read from certain export controlled repositories.

Trade compliance can again decide on the risk of this, but each ECCN can state whether key comments should be redacted or not. The default should preserve comments so a null-config does not do any redaction.

Since this is an account operation and thus has no project and depends only on the subnet's access, irrespective of group membership or project ACLs.

If the client's subnet can read **any** such ECCN (`READ` or `WRITE` under that profile's most-specific CIDR), this plugin will replace any public key comment with `<remote-user>@<remote-ip>` as the entire comment on a new key, ignoring whatever was given on the command.

This uses the authenticated client's Gerrit username and resolved numeric client address.

### AI implementation directives

Apply the decision before the first key write, including when an administrator creates an account with an initial key. Duplicate submissions follow Gerrit's existing behaviour. Listings and add/remove notifications use the stored key directly. See the [write-path contract and test cases](policy-configuration.md#ssh-public-key-registration).


## Initial module

This is written as AI directives for implementation:

The [policy configuration specification](policy-configuration.md) defines file locations, keys, defaults, reload behaviour and consultation points.

- **Integration.** Install the JAR in the site library and bind a `PermissionBackend` wrapper through `gerrit.installModule`. Delegate ACL decisions to Gerrit. Enforce the origin limit on project, ref and change checks, including impersonation, absent users, proposed changes, ref filtering and bulk/conditional checks. Cover HTTP and SSH Git, REST, searches, listings and Gitiles. Direct repository access inside a plugin needs a check at the plugin operation.
- **Origin.** Use the socket peer for direct SSH and direct HTTP. Accept the client address derived from `X-Forwarded-For` only on a proxy listener isolated to trusted proxies that sanitise the header. Include anonymous HTTP. Give approved server maintenance and offline batch work explicit scopes. A missing peer, a plugin identity or dispatch to a worker thread does not establish local trust.
- **Classification.** Preserve inherited `classification` and `removeInheritedClassification` in `refs/meta/config:project.config`. Use the site-managed catalogue at a configurable path. Reload newer files periodically into a validated snapshot and retain the last good snapshot on reload failure. Within each profile, the longest matching IPv4 or IPv6 prefix determines access. Across profiles, the most restrictive result wins. For classified projects, an unknown profile, unavailable origin or catalogue, or unmatched address yields `NONE`. A confirmed unclassified project adds no classification restriction.
- **Administration.** Only administrators and holders of the Trade Compliance capability may change classification assignments or removals. Capability holders still need the usual project access, and the origin constraint applies to administrators too. Use a module/plugin capability and commit, ref-operation and merge validators. Verify direct config updates, review upload and submission independently, including revocation of authority before submit. Preserve existing grants during migration to a namespaced capability.
- **Optional subnet policy.** Reserve a separate site-admin opt-in for `access-ipsubnet`-style rules. A project cannot enable the feature while the site switch is off. If implemented, support its global rules and separately enabled inherited project rules, block precedence and project log-only mode in a distinct evaluator. With both policies active, take the more restrictive result. No project setting, permissive default or log-only decision may relax classification controls. IP-only sites should be able to use subnet rules without an ECCN catalogue or disclosure plugins.

### Group rules per ECCN

As stated, the module also evaluates group eligibility independently of origin access.

Each ECCN profile in the site-managed catalogue may specify allow groups, deny groups, or both.

Groups are referenced by Gerrit group UUID and use Gerrit's effective membership for the user whose access is being checked. This includes nested groups and built-in groups such as *Registered Users*. For user-scoped event delivery, evaluate the subscriber.

| Condition for one effective ECCN, in evaluation order | Group decision |
|---|---|
| Both lists are empty or absent | Allow. Existing profiles impose no group restriction. |
| Member of any deny group | Deny, including when the user also belongs to an allow group. |
| Member of any allow group | Allow. |
| Member of neither set | Apply the profile's explicit unmatched-user default, `yes` or `no`. |

#### AI implementation directives

Require an explicit default whenever either list is populated. Reject a catalogue update that omits it. If a membership lookup needed for the decision fails, deny access for that profile. Only a completed non-match qualifies for the unmatched-user default.

Access requires a group allow for **every effective ECCN**, including inherited classifications. A single denial hides the repository from that user and prevents both reads and writes. Project ACLs, ownership, the Trade Compliance capability and administrator status cannot override it. When all group checks pass, the requested operation must still satisfy origin access, project state and ordinary Gerrit permissions.

### Combined repository policy access

This section gives the specific AI requirements on how to do user and location combination checks.

#### AI implementation directives

`RepositoryOriginAccess.forCurrentRequest(project)` reports origin alone. The permission backend and plugins authorising direct repository access use the combined query:

| Query | Permission subject and origin |
|---|---|
| `RepositoryPolicyAccess.forCurrentRequest(project)` | Usual call for plugin endpoints. Resolve both the user and origin from the current request. |
| `RepositoryPolicyAccess.forCurrentRequest(project, user)` | Use the supplied user for group membership and the current request for its origin. Use this form when Gerrit has selected an explicit permission subject, including during impersonation. |

Both forms return the origin result (`NONE`, `READ` or `WRITE`) if the user passes every effective ECCN's group rules. A group denial or a required membership lookup failure returns `NONE`. The result is an upper bound. Callers must still enforce Gerrit's ACLs and native project state for the operation.

For asynchronous event delivery, restore the subscriber's captured origin before evaluating the subscriber. Supplying a user never changes the origin. Restrict these queries to Gerrit and trusted plugins to avoid exposing account eligibility. Any cached combined result must distinguish permission subjects as well as projects and origins and respect changes to effective membership and policy.

### Git access logging

#### AI implementation directives

When compliance policy causes Gerrit to refuse a recognisable Git fetch, clone or push request over HTTP or SSH, emit one structured `WARN` record in the restricted server log. Include refusals during service discovery or project visibility checks. Preserve hidden-project responses to clients. API permission probes and ordinary ACL refusals do not qualify as Git compliance denials. See the [Git audit contract](policy-configuration.md#git-service-audit).

## Future structured ACL edits

This initial version denies **all** mutations from a `READ` origin. Future exceptions could allow trusted modification of repository meta-data by those with needed repository/admin permissions as long as the repo is readable and they have normal write access. i.e. bypassing the "Read-only" policy of this module _specifically for metadata_.

For example, an otherwise authorised administrator of project (or specific ref-space) could be allowed to add or remove existing, resolved principals on an existing ref pattern, or add a known permission such as Read or Owner to that pattern. Gerrit's ACL representation should determine which principal types can be expressed.

This implies changes to the file consists purely of known ids (e.g. group, user ids) or known "safe" ref strings (because they already exist in the file). New ref strings would not be allowed as someone could use this to transmit long strings of arbitrary data inside a (say) supposed repo regexp match.

There is still risk in this. Any sort of mutation, even with supposedly safe tokens, that can be done programatically from both sides of a ECCN location boundary can still be abused to export data via API access. For example adding a certain number of known groups to a particular ACL block (especially with ALLOW vs DENY vs BLOCK) opens up a way to encode a bitstream that can be "ACKed" on the other side by modifying again.

Since this is an export risk, it remains unimplemented at this time, and all such changes would need some sort of "opt-in/out" policy for different Trade Compliance departments to rule on for risk acceptance in future.

A complicated list of dos and do-nots would naturally make code a lot more complicated and less maintainable in future, so is probably not desired.

### Above Example AI implementation directives

Keep the generic origin result at `READ`. Authorise the specific operation through a typed ACL-edit validator at the access-update boundary. Compare the complete proposed change with the stored ACL, allow only enumerated operations and canonical IDs, and apply ordinary Gerrit authority and project-state checks. Reject new or renamed ref patterns, arbitrary text, reviewer filters and mixed or unrelated changes. A raw `refs/meta/config` push cannot obtain this exception. `NONE` offers no ACL-edit exception.

## Boundaries requiring integration beyond the permission backend

The following names describe proposed interfaces, not existing Gerrit APIs.

| Behaviour required for parity | Integration point |
|---|---|
| Control the comment stored on a newly registered SSH public key. | Add a core account-key registration hook after duplicate detection and before persistence in `VersionedAuthorizedKeys`. Core preserves comments by default. The module supplies the origin-based decision. |
| Suppress restricted change email using the disclosure decision at notification creation, including queued mail. | Add a project-aware notification policy hook to core at creation, **before enqueue**. Carry its immutable decision into the send job and honour it before rendering or delivery. A validator invoked after rendering cannot reconstruct the earlier decision. |
| Deliver SSH events according to the subscriber's origin and current project, branch and change visibility. | Capture a subscriber-origin value at registration in `StreamEvents` and expose it through `UserScopedEventListener` to `EventBroker` at dispatch. A replacement dispatcher can perform visibility checks once it has this context. Preserve private-change and missing/deleted-change handling. |
| Preserve origin across other asynchronous request continuations, while allowing specific server work. | Where existing request scoping is insufficient, expose a transport-neutral origin on core `RequestContext` with explicit capture and restoration at executor boundaries. Keep trusted autonomous work distinct from work submitted by a remote caller. |
| Make repository access limits available to operations outside `PermissionBackend`. | Publish the origin-only and combined queries in the shared site-library API. If adopted upstream, place the interfaces beside Gerrit's permission APIs. Verify lower-level permission paths before retiring their existing checks. |
| Prevent repository or review content leaving through plugin-owned channels. | Expose project classification and disclosure decisions separately from origin access. Apply them at each channel's enqueue, publish or transfer boundary. An authorised reader's IP does not authorise a Slack channel, webhook or backup destination. These plugin-owned decisions need no general core payload filter. |

## Outbound notification policy

Because notifications in gerrit can contain sensitive information such as repos diff, or review commentary that is essentially unbounded length arbitrary text; these disclosures also need to be managed.

Email is by default considered untrusted - most email is stored on cloud servers run by third party providers which might violate export controls; or at minimum would require meetings between trade compliance people and (say for 3E002) signed TSRs.

Slack has similar problems.

Webhooks can vary since we can control the endpoints; so we need to allow-list different webhooks for different ECCNs.

### AI implementation directives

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

## AI directives for acceptance testing

Run the 3.14.5 access cases against the base server with the module installed. Exercise SSH, direct HTTP, trusted forwarded HTTP and anonymous requests from denied, read-only and writable ranges. Cross these with ordinary ACL denial and native project read-only state. Verify hidden listings, ref filtering, fetch, push, review and config mutations, classification inheritance and all classification update paths. Verify disabled optional subnet settings have no effect.

For group policy, verify empty lists, allow-only and deny-only lists, both unmatched defaults, overlapping membership, nested and built-in groups, and lookup failure. Give two users the same IP and project ACLs but different group eligibility. Both must receive the same origin status while only the eligible user can see the repository. Include an inherited ECCN that denies an otherwise eligible administrator, an eligible user blocked by a ref ACL, and an eligible user attempting to write from a read-only origin.

Verify that both combined queries agree when passed the current user. With the request origin fixed, switch the explicit subject between an eligible and an ineligible user and verify that only group eligibility changes. For event delivery, give the publisher and subscriber different origins and verify that the subscriber's origin and membership determine visibility.

Claim full export-control parity only after exercising the consumer integrations as well: change classification in both directions while email is queued, connect simultaneous event subscribers from different origins, check notification payloads for content, reclassify a cached broadcast source and revoke backup approval while replication is pending.

For outbound policy, exercise the same event with full email, metadata-only Slack, one approved full webhook URL and a second denied URL. Verify that a second, more restrictive ECCN wins, that a different path does not inherit full approval, and that retries and redirects cannot disclose the full payload to an unapproved destination.
