<!--
This file is part of CPAchecker,
a tool for configurable software verification:
https://cpachecker.sosy-lab.org

SPDX-FileCopyrightText: 2007-2026 Dirk Beyer <https://www.sosy-lab.org>

SPDX-License-Identifier: Apache-2.0
-->

# Generating the DSS JSON schema

The generator lives under documentation because Victools is not an approved CPAchecker dependency.

From the repository root, build CPAchecker, download the generator’s dependencies, and run it:

```sh
ant build-project
mvn -f doc/dss-schema/pom.xml dependency:copy-dependencies \
  -DoutputDirectory=/tmp/dss-schema-deps
mkdir -p /tmp/dss-schema-classes
CP="/tmp/dss-schema-deps/*:classes:lib/*:lib/java/runtime/*"
javac -cp "$CP" -d /tmp/dss-schema-classes doc/dss-schema/DssSchemaGenerator.java
java -cp "/tmp/dss-schema-classes:$CP" \
  org.sosy_lab.cpachecker.tools.schema.DssSchemaGenerator \
  output/dss-schema/dss-message-schema.json
```

The output path is optional; the generator uses `output/dss-schema/dss-message-schema.json` by
default.
