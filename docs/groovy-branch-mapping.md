# Generated endpoint branch provenance (comparison only)

`mapGeneratedBranches` pairs a **single probe-merged JaCoCo report** with each
measured generated output and build mode. The caller must record `output`,
`mode`, SHA-256 of the exact compiler input (`sourceSha256`), and SHA-256 of the
report (`reportSha256`) during collection, and supply the report as `xml`.
Rebuild the origins from the same revision before mapping. These checks detect
stale inputs but do not prove that a caller supplied a complete class directory.

- A `cut` claims only the production block, before origin mapping. A `whole`
  reference owns the endpoint's branches whenever it exists. This does not
  prevent the separate line-only evidence from recording lines hit in cuts.
- For a source shared by selected builds, explicitly choose one reference
  output for its decisions. Other builds do not contribute branch hits. If
  they report a branch the named owner cannot account for, stop and investigate
  rather than treating the owner's missing evidence as a zero denominator.
- Pass the branch map as the second argument to `genericXml` for a separate
  comparison report. Do not replace the existing unqualified call to `genericXml`
  in the coverage runner. Generic XML stores `mb + cb` and `cb`, not source-level
  predicates, and retains branch-bearing syntax lines.

Offline proof against an unchanged `confluenceDCspaceInfo` cut: Groovy 3.0.21,
Java 17, JaCoCo 0.8.13, complete compiled cut run against those same bytes.
Lines 106–447 of the generated input mapped **246** raw slots and **92** hits
into 46 canonical lines in `confluence/confluenceDCspaceInfo.groovy` and
`shared/configscan/SalReadOnly.groovy`. Another 278 slots outside the cut
(header and appended suite) did not contribute. The alternative Generic XML
retained all 246 mapped slots and 92 hits. The default line-only report
serialized byte-for-byte identically. This is neither a whole-endpoint result
nor a Sonar condition-count acceptance test.
