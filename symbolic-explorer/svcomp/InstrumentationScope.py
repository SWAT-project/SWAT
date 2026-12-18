"""
The executor's instrumentation scope, for the static pre-analysis.

The walk pairs the graph with the executor's trace, which has branches only in the classes the
executor instruments (``instrumentation.includePackages`` / ``excludePackages``, longest prefix
wins; executor ``Util.inScope``). Without the scope the extractor expands every class on the
classpath, so a third-party jar the executor leaves alone desyncs the walk. With
``--instrumented-include`` / ``--instrumented-exclude`` (cfg-extraction ``ApplicationScope``) the
rest of the classpath becomes library code, like the JDK, except what the graph must keep
expanding to stay sound (asserts, classes that know application code, ...).

The scope is read by the executor's own code, never reimplemented here (its defaults are in
``Config``): class preparation reports it (``Prepare``'s JSON, ``instrumentation``), and runs
without preparation ask the helper main ``de.uzl.its.swat.prepare.InstrumentationScope`` with the
executor JVM's configuration. If neither works, the extractor gets no scope (the whole classpath
expanded, as before), which is sound. ``--sa-whole-classpath`` asks for that.
"""

import json
import subprocess
from dataclasses import dataclass
from typing import Any

import log

logger = log.get_logger()

HELPER_CLASS = "de.uzl.its.swat.prepare.InstrumentationScope"
HELPER_TIMEOUT_S = 30


@dataclass(frozen=True)
class Scope:
    """The executor's effective include and exclude lists (slash-separated prefixes), and where
    they come from ('prepare' or 'helper')."""
    include: tuple[str, ...]
    exclude: tuple[str, ...]
    source: str

    def as_dict(self) -> dict[str, Any]:
        return {'source': self.source, 'include': list(self.include), 'exclude': list(self.exclude)}


def parse(value: Any, source: str) -> Scope | None:
    """The scope from its JSON object ({"include": [...], "exclude": [...]}), None if malformed."""
    if not isinstance(value, dict):
        return None
    include, exclude = value.get('include'), value.get('exclude')
    if not isinstance(include, list) or not isinstance(exclude, list) \
            or not all(isinstance(p, str) for p in include + exclude):
        return None
    return Scope(tuple(include), tuple(exclude), source)


def from_prepare(result: Any) -> Scope | None:
    """The scope class preparation reported (Prepare's ``instrumentation``), None if it has none."""
    return parse(result.get('instrumentation') if isinstance(result, dict) else None, 'prepare')


def query(java: str, agent: str | None, config: str | None, defines: list[str] | None = None,
          user_facts: bool = False) -> tuple[Scope | None, str | None]:
    """Asks the executor's helper main for the scope, with the executor JVM's configuration
    (-Dconfig.path and its other -D options). Returns (scope, None), or (None, why not)."""
    if not agent:
        return None, 'no agent jar'
    cmd = [java or 'java', '-Xmx256m',
           *([f'-Dconfig.path={config}'] if config else []),
           *(['-DuserFacts=true'] if user_facts else []),
           *(defines or []),
           '-cp', agent, HELPER_CLASS]
    try:
        proc = subprocess.run(cmd, capture_output=True, text=True, timeout=HELPER_TIMEOUT_S)
        if proc.returncode != 0:
            return None, f'exit status {proc.returncode}: {proc.stderr.strip()[-300:]}'
        lines = proc.stdout.strip().splitlines()
        scope = parse(json.loads(lines[-1]) if lines else None, 'helper')
        return (scope, None) if scope is not None else (None, 'malformed output')
    except Exception as e:  # noqa: BLE001 - without the scope the pre-analysis is only less precise
        return None, f'{type(e).__name__}: {e}'


def extractor_args(scope: Scope) -> list[str]:
    """The extractor's options for the scope (cfg-extraction CLAUDE.md, "Instrumentation scope").

    Each list joined with ':', which the extractor splits as the executor's Config.readList does.
    The `=` form keeps an empty value one argument, and an older extractor ignores the unknown
    option. An empty include list goes as "" (which the extractor reads as [""], matching like an
    empty list); an empty exclude list is left out, since [""] would exclude everything.
    """
    args = [f"--instrumented-include={':'.join(scope.include)}"]
    if scope.exclude:
        args.append(f"--instrumented-exclude={':'.join(scope.exclude)}")
    return args


def resolve(args: Any, prepared: Scope | None, java: str | None, agent: str | None, config: str | None,
            defines: list[str] | None = None, user_facts: bool = False) -> tuple[Scope | None, str | None]:
    """The scope to pass to the extractor: none with --sa-whole-classpath; else the one class
    preparation reported, else the helper's. Returns (scope, None), or (None, why there is none)."""
    if getattr(args, 'sa_whole_classpath', False):
        return None, '--sa-whole-classpath'
    if prepared is not None:
        return prepared, None
    scope, why = query(java or 'java', agent, config, defines, user_facts)
    if scope is None:
        logger.warning(f'[EXPLORER] The instrumentation scope is unknown ({why}): the static pre-analysis '
                       f'expands the whole classpath')
    return scope, why
