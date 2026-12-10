# Test vectors

`histogram-v1.json` pins the histogram bucket scheme and the metric flush payloads. Both the
TypeScript (`clients/typescript/test/metrics.test.ts`) and the Java
(`clients/java/src/test/java/.../MetricRegistryTest.java`) tests load it, so the two clients stay
identical. Change it only together with a new version of the scheme.
