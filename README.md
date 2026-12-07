# Co-op Speedrun client pack

[packwiz](https://packwiz.infra.link) metadata for the Prism instance in the `client-pack` release. Before every launch the instance runs `packwiz-installer-bootstrap.jar` against `pack.toml` on this branch (`packwiz`), which downloads any mod that changed and removes the old jar.

`pack.json` is the source; `pack.toml`, `index.toml` and `mods/` are generated from it.

## Releasing a new srp-client

```sh
gh release upload client-pack srp-client-X.Y.Z.jar -R JVenberg/SpeedRunPlus
node tools/build.mjs srp-client path/to/srp-client-X.Y.Z.jar
git commit -am "srp-client X.Y.Z" && git push fork packwiz
```

Players get it on their next launch (raw.githubusercontent.com caches for about 5 minutes). To change another mod, edit its entry in `pack.json` and run `node tools/build.mjs`.
