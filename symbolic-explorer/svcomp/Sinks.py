"""
Sink checks (--sinks): calls to listed sinks are checked for attacks.

The list (a file in cfg-extraction's SinkList format, or ``default``: command, SQL, path, URL,
HTML, header and expression-language injection) goes to three places:

- the executor (``-Dsinks``): its sink rewrite (instrument/rewrite/SinkTransformer) inserts a call
  to the oracle ``de.uzl.its.sinkcheck.SinkChecks`` before each listed call; on an attack (the
  canary escaping the argument's syntax) it prints a line starting with ``SWAT sink violation`` and
  throws an AssertionError with the same message, so a violation counts also when the program
  catches it (valid-assert);
- class preparation: Prepare runs the rewrite ahead of time and adds the prepared oracle to the
  classpath (``extraClasspath``), so that the extractor expands it like application code;
- the extractor (``--sinks``): sink calls are target points (also raw ones, in classes it sees
  unprepared), and it reports calls that may run a listed sink under an owner the list does not
  name (``unlistedSinkOverrides``): the executor matches the owner the call instruction names, so
  it does not check those.

Two properties use the checks (sv-comp mode; ``check_args`` rejects ``--sinks`` with any other,
whose violation a failed check's AssertionError would cut off):

- valid-assert with ``--sinks``: a sink violation is one more failing assert, next to the program's
  own; the graph's targets are ``assertionPointIds`` (asserts and sink checks);
- ``no-injection.prp`` (``NO_INJECTION``): only a sink violation is a violation, the program's own
  AssertionErrors end their path like any uncaught exception (no SAFE then, as under valid-assert).
  It implies ``--sinks default`` unless ``--sinks`` names a list. The graph's targets are
  ``sinkPointIds``: the sink calls, the oracle's AssertionErrors in prepared classes, the triggers
  of static initializers and (if a callback may reach a sink, ``callbacksReachingSink``) every
  library call that may call back, all for sinks alone.

Soundness: the property pre-check runs on the original classes, which have no checks, so it is
off with sinks. SAFE needs a graph built with the same sinks that reports no unlisted owners, and no class that
preparation failed on (``safe_refusal``); without the pre-analysis there is no SAFE with sinks. A
class the executor's load-time rewrite fails on runs unchecked: it then stops tracking
(RewriteTransformer), so that run's trace is context loss.
"""

import os
from typing import Any

MARKER = "SWAT sink violation"
# The property whose violations are the sink checks' alone
NO_INJECTION = "no-injection.prp"
# The sv-comp properties --sinks may be used with: under any other a failed check (an
# AssertionError) would end its path unseen and hide the violation behind it
PROPERTIES = ("valid-assert.prp", NO_INJECTION)


def is_no_injection(args: Any) -> bool:
    return os.path.basename(getattr(args, "property", None) or "") == NO_INJECTION


def spec(args: Any) -> str | None:
    """The sink list of the run: ``default``, an absolute file path, or None. no-injection
    without ``--sinks`` checks the default list."""
    value = getattr(args, "sinks", None)
    if not value:
        return "default" if is_no_injection(args) else None
    return value if value == "default" else os.path.abspath(value)


def jvm_defines(args: Any) -> list[str]:
    """The executor's (and Prepare's) -D option for the sink list."""
    s = spec(args)
    return [f"-Dsinks={s}"] if s else []


def extractor_args(args: Any) -> list[str]:
    s = spec(args)
    return ["--sinks", s] if s else []


def is_violation_line(line: str) -> bool:
    """Whether an output line of the target reports a sink violation (the oracle's line, or its
    AssertionError)."""
    return line.lstrip().startswith(MARKER) or f"java.lang.AssertionError: {MARKER}" in line


def safe_refusal(graph: Any, preparation_failed: list[str] | None = None) -> str | None:
    """Why a SAFE verdict with sinks cannot stand, or None: class preparation must have rewritten
    every class (``ClassPreparation.failed``: a class it failed on is in the graph without its
    checks; the executor stops tracking if the load-time rewrite fails too, else the walk may only
    desync), and the graph must have been built with sinks and find no call that may run a listed
    sink under an unlisted owner."""
    if preparation_failed:
        return (f"class preparation failed on {len(preparation_failed)} class(es), whose sink checks the "
                f"graph lacks: {preparation_failed[:3]}")
    metadata = (getattr(graph, "json_graph", None) or {}).get("metadata") if graph is not None else None
    if not metadata:
        return "no static pre-analysis graph checked the calls through owners the sink list does not name"
    if "sinks" not in metadata:
        return "the static pre-analysis graph was built without sinks"
    overrides = metadata.get("unlistedSinkOverrides") or []
    if overrides:
        return f"{len(overrides)} call(s) may run a listed sink under an unlisted owner, unchecked: {overrides[:3]}"
    return None
