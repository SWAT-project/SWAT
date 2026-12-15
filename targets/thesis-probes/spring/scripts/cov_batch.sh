#!/bin/bash
# Spring probe: JaCoCo coverage of SWAT's requests for every SUT (the coverage table in README.md).
# For each SUT it runs replay_cov.py twice: "baseline" (startup only, no requests) and "swat" (every
# request of the SUT's emb_run.py runs replayed).
#
# Input: the run directories of emb_run.py under $WORK_DIR/runs (scs from runs/scs-v2,
# restcountries from runs/rc-v2, the others as listed below), including the SA classpath that
# emb_run.py extracted to runs/<batch>/classes/. The market line also expects
# runs/real/classes/market-sut/lib-extract: BOOT-INF/lib/market-core-*.jar unzipped by hand.
# session-service needs MongoDB on port 18290 (see README.md, "Files").
# Output: $WORK_DIR/cov/<sut>-<baseline|swat>/coverage.json.
#
# Environment: WORK_DIR (default: the current directory), SWAT_DIR, EMB_DIR, JACOCO_DIR; LABELS
# (default "baseline swat"), SKIPNCS=1 skips ncs. The script runs only the "swat" label for ncs; the
# ncs baseline was measured with the same command without --runs.
PROBE_DIR=${PROBE_DIR:-$(cd "$(dirname "$0")/.." && pwd)}
SWAT_DIR=${SWAT_DIR:-$(cd "$PROBE_DIR/../../.." && pwd)}
WORK_DIR=${WORK_DIR:-$PWD}
EMB=${EMB_DIR:?set EMB_DIR to the EMB checkout}
cd "$WORK_DIR"
P=$SWAT_DIR/targets/sv-comp/scripts/.venv/bin/python3
R="$P -I $PROBE_DIR/scripts/replay_cov.py --port 18292 --out cov"
O="--java-opt=--add-opens=java.base/java.lang=ALL-UNNAMED --java-opt=--add-opens=java.base/java.lang.invoke=ALL-UNNAMED --java-opt=--add-opens=java.base/java.util=ALL-UNNAMED --java-opt=--add-opens=java.base/java.lang.reflect=ALL-UNNAMED"
[ -z "$SKIPNCS" ] && $R --name ncs --label swat --jar suts/ncs/target/rest-ncs-sut.jar --includes 'org.restncs.*' --classfiles runs/ncs/classes/rest-ncs-sut/BOOT-INF/classes --runs 'runs/ncs/ncs-*'
SCSC=$(ls -d runs/scs*/classes/rest-scs-sut/BOOT-INF/classes | head -1)
set -f
for l in ${LABELS:-baseline swat}; do r=""; [ $l = swat ] && r="--runs runs/scs-v2/scs-*"; $R --name scs --label $l --jar suts/scs/target/rest-scs-sut.jar --includes 'org.restscs.*' --classfiles $SCSC $r; done
for l in ${LABELS:-baseline swat}; do r=""; [ $l = swat ] && r="--runs runs/rc-v2/rc-*"; $R --name restcountries --label $l $O --jar $EMB/jdk_8_maven/cs/rest/original/restcountries/target/restcountries-sut.jar --includes 'eu.fayder.*' --classfiles runs/real/classes/restcountries-sut/BOOT-INF/classes $r; done
H2="--java-opt=-Dspring.datasource.url=jdbc:h2:mem:testdb;DB_CLOSE_DELAY=-1 --java-opt=-Dspring.jpa.database-platform=org.hibernate.dialect.H2Dialect --java-opt=-Dspring.datasource.username=sa --java-opt=-Dspring.datasource.password"
for l in ${LABELS:-baseline swat}; do r=""; [ $l = swat ] && r="--runs runs/features/fs-*"; $R --name features --label $l $O $H2 --jar $EMB/jdk_8_maven/cs/rest/original/features-service/target/features-service-sut.jar --includes 'org.javiermf.*' --classfiles runs/features/classes/features-service-sut/BOOT-INF/classes $r 2>&1 | tail -1; done
PP="--java-opt=-Dspring.datasource.url=jdbc:h2:mem:testdb;DB_CLOSE_DELAY=-1;MVCC=true --java-opt=-Dspring.jpa.database-platform=org.hibernate.dialect.H2Dialect --java-opt=-Dspring.datasource.username=sa --java-opt=-Dspring.datasource.password --java-opt=-Dspring.jpa.hibernate.ddl-auto=create-drop --java-opt=-Ddocuments.path=$WORK_DIR/runs/pp-docs"
for l in ${LABELS:-baseline swat}; do r=""; [ $l = swat ] && r="--runs runs/real/pp-*"; $R --name proxyprint --label $l $O $PP --setup POST /admin/seed --jar $EMB/jdk_8_maven/cs/rest/original/proxyprint/target/proxyprint-sut.jar --includes 'io.github.proxyprint.*' --classfiles runs/real/classes/proxyprint-sut/BOOT-INF/classes $r; done
for l in ${LABELS:-baseline swat}; do r=""; [ $l = swat ] && r="--runs runs/real/mk-*"; $R --name market --label $l --jar $EMB/jdk_11_maven/cs/rest-gui/market/market-rest/target/market-sut.jar --includes 'market.*' --classfiles runs/real/classes/market-sut/BOOT-INF/classes --classfiles runs/real/classes/market-sut/lib-extract $r; done
SS="--app-arg=--spring.data.mongodb.uri=mongodb://127.0.0.1:18290/session --app-arg=--spring.cache.type=NONE"
for l in ${LABELS:-baseline swat}; do r=""; [ $l = swat ] && r="--runs runs/session/ss-*"; $R --name session --label $l $SS --jar $EMB/jdk_8_maven/cs/rest/original/session-service/target/session-service-sut.jar --includes 'org.cbioportal.*' --classfiles runs/session/classes/session-service-sut/BOOT-INF/classes $r; done
echo done
