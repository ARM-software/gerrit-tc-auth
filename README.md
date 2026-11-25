# tcauth

This site library adds a repository access policy to Gerrit 3.14.5. Site
administrators define classification profiles. Projects inherit assignments
through `refs/meta/config`. Gerrit's permission backend intersects the
applicable profiles with the caller's ordinary permissions.

## Build and test

Place this checkout at `plugins/tcauth` in the Gerrit 3.14.5 source
tree. From the root of the Gerrit checkout, run:

```sh
bazel build //plugins/tcauth:tcauth
bazel test //plugins/tcauth:tcauth_tests
```

The resulting site library is `bazel-bin/plugins/tcauth/tcauth.jar`.
To exercise the wire protocols, build Gerrit's headless WAR and run the
disposable-site test with Java 21, Git and OpenSSH on the path:

```sh
bazel build //:headless
python3 plugins/tcauth/tools/test-site.py bazel-bin/headless.war \
    bazel-bin/plugins/tcauth/tcauth.jar
```

Build `//plugins/gitiles:gitiles` and add
`--gitiles bazel-bin/plugins/gitiles/gitiles.jar` to the site test to check
file visibility through Gitiles. The site test uses loopback listeners and
removes its temporary site and SSH keys on exit.

See the [installation and configuration guide](src/main/resources/Documentation/config.md)
and [integration boundaries](src/main/resources/Documentation/about.md).
The [specification](specs/top-level.md) describes the intended coverage
across Gerrit and its plugins.
