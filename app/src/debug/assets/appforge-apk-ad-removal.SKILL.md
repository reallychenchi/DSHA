---
name: apk-ad-removal
description: Plan and remove a locally simulated ad from the authorized AppForge Android fixture.
---

Recipe version: `appforge-fixture-ad-v1`

Run `appforge_analyze_apk` on the current task's staged single APK. Use the APK package, input SHA-256, and exact decoded resource as evidence. This recipe matches `cn.appforge.sprint1.adfixture`, version code 1, and the boolean resource `fixture_ad_enabled` set to `true`. Produce a plan to change that one resource to `false` and build a side-by-side package `cn.appforge.sprint1.adpatched`. Preserve the original and retain the article content.

Show the plan and its digest to the user. The Android host owns approval and signing. The tool `appforge_build_apk` is available only in the separately authorized build phase. Do not infer general ad-removal support from this fixture. Validate the side-by-side package at runtime by checking that the article remains visible and the simulated banner disappears.
