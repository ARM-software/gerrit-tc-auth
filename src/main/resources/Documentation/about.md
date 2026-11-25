# About tcauth

A classification can limit a repository to writable, readable or hidden
for a given client IP. It can also restrict access to members of Gerrit
groups. Both checks apply to administrators. Ordinary ACLs still determine
which refs and changes an eligible caller may read or modify.

Project-aware plugins can query `RepositoryOriginAccess` for the origin's
access ceiling or `RepositoryPolicyAccess` to include the user's effective
groups. An endpoint which opens a repository directly must make its own
authorization check. A successful query grants no Gerrit permission.

## Git denial logs

The restricted Gerrit application log records a `WARN` with
`outcome=policy_denied` when a policy decision refuses a recognised Git
service. Search by project, service, resolved client IP or catalogue
generation. A client can make separate discovery and pack requests over
HTTP. Gerrit's regular access logs continue to describe transport outcomes.

The module identifies the service using Gerrit 3.14.5 call sites. Run the
protocol tests when changing Gerrit versions, particularly for repositories
hidden during SSH argument parsing. Ordinary ACL failures and permission
probes should contribute zero Git policy warnings.

## Notification and background consumers

Outbound disclosure uses a separate decision. A caller with permission to
read a change may trigger a notification whose destination is approved only
for metadata. Email, Slack and webhook producers must call
`NotificationAccess` before enqueueing. Preserve the decision, destination
and permitted payload on retries. Disable webhook redirects. Suppress
metadata-only email until a safe template exists.

Installing the module alone does not filter existing senders. Replication
needs its own destination check before scheduling and before transfer.
SSH event subscribers need their origin restored at dispatch, and event
history needs ordinary ref and change visibility checks on retrieval.
Integrations that enqueue user work must retain the caller's origin across
thread boundaries. Reserve internal scope for autonomous server work.
