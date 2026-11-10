---
name: apk-label
description: Rename the launcher label of the authorized AppForge Android fixture.
---

Recipe version `appforge-fixture-label-v1`.

Use `appforge_analyze_apk` to verify the staged package, input SHA-256 and exact application label in the decoded manifest. Propose changing `AppForge Ad Fixture` to `AppForge Renamed Fixture` and assigning the managed side-by-side package name. Keep the article and the simulated ad.

Show the plan before requesting approval. Run `appforge_build_apk` only after Android approval. Android owns signing, installation confirmation and runtime verification.
