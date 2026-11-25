# Arm deployment specifics

The behavioural reference is Arm's 3.14.5 port at `94f89090d2`, relative to `3.14.5-arm` at `57afa5b226`. This specification distinguishes the initial module from the integrations needed for full export-control coverage. See the [top-level specification](top-level.md) for the shared requirements.

- **Subnet policy.** Arm deployments disable the optional `access-ipsubnet`-style project policy by default.
- **nsplugin.** Before namespace-driven repository creation, require `RepositoryPolicyAccess.forCurrentRequest(parent)` to return `WRITE` on the prospective parent, using the effective inherited policy. A denied request must leave no repository behind.
- **Initial disclosure profiles.** Preserve ordinary email, Slack and webhook behaviour for unclassified projects. For `EAR99`, configure full email and Slack where approved, and explicit full webhook approvals for intended URLs. For the other initial ECCNs, start with suppressed email and metadata-only Slack and webhooks. Site administrators can grant exceptions independently for each channel or deny a particular webhook URL altogether.
