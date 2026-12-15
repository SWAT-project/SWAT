# Environment of the Defects4J probe (source it): Defects4J v3.0.1 with its own JDK 11, Perl modules
# and Subversion, all installed under the work directory $PROBE_DIR as in the probe.
#   $PROBE_DIR/defects4j  Defects4J checkout (tag v3.0.1, `./init.sh` run)
#   $PROBE_DIR/jdk11      Temurin JDK 11 (Defects4J v3 needs 11)
#   $PROBE_DIR/perl5      Perl modules from cpanminus (cpanfile of Defects4J, Perl::Critic skipped)
#   $PROBE_DIR/bin/svn    Subversion (from conda-forge; Chart is an svn repository)
export PROBE_DIR=${PROBE_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)}
export D4J_HOME=${D4J_HOME:-$PROBE_DIR/defects4j}
export PERL5LIB=$PROBE_DIR/perl5/lib/perl5:$PERL5LIB
export JAVA_HOME=${JDK11_HOME:-$PROBE_DIR/jdk11}
export PATH=$D4J_HOME/framework/bin:$JAVA_HOME/bin:$PATH
export TZ=America/Los_Angeles
export JDK17=${JDK17:-/usr/lib/jvm/java-17-openjdk-amd64}
export PATH=$PATH:$PROBE_DIR/bin
