# Test report

Generated from the Maven Surefire XML reports of one run on a developer laptop (Windows 11, Docker 29.10.1, openjdk version "21.0.13.1" 2026-11-17 LTS).

Command (from `backend/`): `mvn verify` — or, without repackaging the jar: `mvn test-compile surefire:test failsafe:integration-test failsafe:verify`.

`RulesIT` starts **two backend instances** (in-process Spring contexts on separate ports) against **one PostgreSQL 16** in Testcontainers and sends requests in parallel to both. Each R-test fails when its rule is broken.

## UnitTest — 15 tests, 0 failures, 0 errors, 0 skipped, 0.2 s

| Test | Result | Time (s) |
|---|---|---|
| `parserEdgeCases` | pass | 0.01 |
| `parser(String, String, String)[1]` | pass | 0.01 |
| `parser(String, String, String)[2]` | pass | 0.00 |
| `parser(String, String, String)[3]` | pass | 0.02 |
| `parser(String, String, String)[4]` | pass | 0.00 |
| `parser(String, String, String)[5]` | pass | 0.01 |
| `parser(String, String, String)[6]` | pass | 0.00 |
| `parser(String, String, String)[7]` | pass | 0.00 |
| `parser(String, String, String)[8]` | pass | 0.00 |
| `parser(String, String, String)[9]` | pass | 0.01 |
| `parser(String, String, String)[10]` | pass | 0.00 |
| `parser(String, String, String)[11]` | pass | 0.00 |
| `alertJsonShapeMatchesContract` | pass | 0.02 |
| `zonesFromThePack` | pass | 0.01 |
| `commandTable` | pass | 0.00 |

## RulesIT — 8 tests, 0 failures, 0 errors, 0 skipped, 30.1 s

| Test | Result | Time (s) |
|---|---|---|
| `r6_bad_lines_are_isolated_counted_and_inspectable` | pass | 0.75 |
| `r5_every_change_is_audited_and_audit_is_append_only` | pass | 0.37 |
| `contract_errors_are_problem_json` | pass | 0.07 |
| `r2_out_of_order_parallel_delivery_converges_to_newest` | pass | 0.16 |
| `r1_redelivery_in_parallel_on_both_instances_changes_nothing` | pass | 0.13 |
| `r3_one_active_alert_per_asset_and_zone_then_new_after_resolve` | pass | 0.21 |
| `r2_late_report_is_track_only_and_raises_no_alert` | pass | 0.12 |
| `r4_parallel_claims_exactly_one_wins` | pass | 0.16 |

**Total: 23 tests, 0 failed.**
