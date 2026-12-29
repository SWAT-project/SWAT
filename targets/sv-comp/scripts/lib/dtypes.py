from pathlib import Path
from typing import Optional, TypedDict
import enum

class ExpectedVerdict(enum.Enum):
    VIOLATION = False
    SAFE = True

class Verdict(enum.Enum):
    VIOLATION = "== ERROR"
    SAFE = "== OK"
    UNKNOWN = "== DONT-KNOW"
    NO_SYMBOLIC_VARS = "== NON-SYMBOLIC"
    
class VerificationCategory(enum.Enum):
    VALID_ASSERT_PRP = "valid-assert.prp"
    NO_RUNTIME_EXCEPTION_PRP = "no-runtime-exception.prp"
    NO_DEADLOCK_PRP = "no-deadlock.prp"
    # SWAT's own (swat-benchmarks): only a sink check's violation counts (explorer svcomp/Sinks.py)
    NO_INJECTION_PRP = "no-injection.prp"

class Command(TypedDict):
    target_dir: Path
    target: Path
    log_dir: Path
    command: list[str]
    
class VerificationResult(TypedDict):
    points: int
    case: str
    
class VerificationTask(TypedDict):
    category: VerificationCategory
    verdict: ExpectedVerdict
    file_path: Path
    input_files: list[Path]
    command: Optional[Command]
    result: Optional[VerificationResult]
    # The java/ folder of the benchmark dir the task was found in; logs mirror paths below it.
    benchmark_root: Path
    # The task's labels assume the hand-written facts in its source (explorer --user-facts)
    user_facts: bool
    # The task's labels assume sink checks with this list ('default' or an absolute file; explorer --sinks)
    sinks: Optional[str]
    
    