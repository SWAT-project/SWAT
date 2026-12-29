from .selection import extract_testcases, task_rel_dir
import datetime
import json
import logging
import socket
from pathlib import Path
from pprint import pformat
from typing import Optional
from .dtypes import Command, VerificationCategory, VerificationTask

logging.basicConfig(level=logging.INFO)
logger = logging.getLogger(__name__)

SCRIPT_DIR = Path(__file__).resolve().parent.parent  # Now in lib/, so go up one more level
BASE_PATH = SCRIPT_DIR.parents[2]
PYENV_PATH = SCRIPT_DIR / '.venv' / 'bin' / 'python3'


def is_port_available(port: int) -> bool:
    """
    Check if a port is available for binding.

    Args:
        port: The port number to check

    Returns:
        True if the port is available, False if occupied
    """
    sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    try:
        sock.bind(('127.0.0.1', port))
        sock.close()
        return True
    except OSError:
        return False


def generate_command(ver_task: VerificationTask, logging_dir: Path, port: int=8087, config_file:str = 'swat.cfg', no_sa: bool = False, parallel_sa: bool = False, sa_rank_distance: bool = False, sa_no_callback_targets: bool = False, no_sa_slicing: bool = False, no_loop_summaries: bool = False, no_property_precheck: bool = False, no_prepare_classes: bool = False, no_user_facts: bool = False, no_prefer_small_models: bool = False, solver_rlimit: int = 0, cpu_limit_s: Optional[int] = None, search_order: str = 'coverage', sa_no_runtime_exception: bool = False) -> list[str]:


    test_case_dir = ver_task['file_path'].parent
    agent_path = BASE_PATH / 'symbolic-executor' / 'lib' / 'symbolic-executor.jar'
    config_path = SCRIPT_DIR / '..' / config_file
    library_path = BASE_PATH / 'libs' / 'java-library-path'
    sa_path = BASE_PATH.parent / 'cfg-extraction'
    # The graph has target points for valid-assert, no-runtime-exception and no-injection only (the
    # explorer enforces this too, see StaticPreAnalysis.SA_TARGETS). Under no-runtime-exception it is
    # opt-in: sound, but it costs more than it saves on sv-benchmarks so far (see CLAUDE.md, Targets
    # per property). Under no-injection SAFE needs the graph (svcomp/Sinks.py).
    sa_properties = (VerificationCategory.VALID_ASSERT_PRP, VerificationCategory.NO_INJECTION_PRP) + \
        ((VerificationCategory.NO_RUNTIME_EXCEPTION_PRP,) if sa_no_runtime_exception else ())
    no_sa = no_sa or ver_task['category'] not in sa_properties

    base_command: list[str] = [str(PYENV_PATH), "-u", str(BASE_PATH / 'symbolic-explorer' / 'SymbolicExplorer.py'),
                    "-prp", ver_task['category'].value,
                    "--agent", str(agent_path),
                    "--config", str(config_path),
                    "-z3", str(library_path),
                    "--logdir", str(logging_dir),
                    "--mode", "sv-comp",
                    "--port", str(port),
                    "--target", "Main"] + \
                    ([] if no_sa else ["--sa-path", str(sa_path)]) + \
                    (["--parallel-sa"] if parallel_sa and not no_sa else []) + \
                    (["--sa-rank-distance"] if sa_rank_distance and not no_sa else []) + \
                    (["--sa-no-callback-targets"] if sa_no_callback_targets and not no_sa else []) + \
                    (["--no-sa-slicing"] if no_sa_slicing and not no_sa else []) + \
                    (["--no-loop-summaries"] if no_loop_summaries else []) + \
                    (["--no-property-precheck"] if no_property_precheck else []) + \
                    (["--no-prepare-classes"] if no_prepare_classes else []) + \
                    (["--user-facts"] if ver_task.get('user_facts') and not no_user_facts else []) + \
                    (["--sinks", ver_task['sinks']] if ver_task.get('sinks') else []) + \
                    (["--no-prefer-small-models"] if no_prefer_small_models else []) + \
                    (["--solver-rlimit", str(solver_rlimit)] if solver_rlimit else []) + \
                    ["--search-order", search_order] + \
                    (["--cpu-limit", str(cpu_limit_s)] if cpu_limit_s else [])

    cp: list[str] = []
    inputs: list[str] = []
    for input_file in ver_task['input_files']:
        inputs.append(str((test_case_dir / input_file).resolve()))
        cp.append(inputs[-1])
    # Once, after the task's entries (it was appended per input file before 2026-11-12, so older
    # runs have it several times and their prepared directories are numbered 0, 2, 4, ...)
    cp.append(str(BASE_PATH / 'libs' / 'java-library-path' / 'com.microsoft.z3.jar'))

    # The explorer writes the violation witness (witness.yml/witness.graphml) to <logging_dir>/witness
    # from the trace of the violating execution; it needs the task's input files and property file.
    property_path = test_case_dir.parent / 'properties' / ver_task['category'].value
    witness_args: list[str] = ["--witness-dir", "witness",
                               "--witness-property", str(property_path.resolve()),
                               "--producer-version", "local",
                               "--witness-input"] + inputs
    return base_command + witness_args + ["--classpath"] + cp




def new_run_timestamp() -> str:
    """Returns a timestamp identifying a single run, shared across all its outputs."""
    return datetime.datetime.now().strftime("%Y%m%d_%H%M%S")


def run_dir(run_timestamp: str) -> Path:
    """The directory holding a non-debug run's logs/ and results/."""
    return SCRIPT_DIR / '..' / 'runs' / f"run_{run_timestamp}"


def write_run_info(run_dir: Path, **settings) -> Path:
    """Writes run_info.json with the settings of a run into its run dir.

    sa_mode is 'none', 'sequential' (the default: exploration waits for the pre-analysis) or
    'parallel' (--parallel-sa: the pre-analysis runs in the background). In 'parallel' runs the
    static_pre_analysis timing stage is ~0 and its wall time is static_pre_analysis_wall.
    """
    path = run_dir / 'run_info.json'
    path.write_text(json.dumps({'format_version': 1, **settings}, indent=2) + '\n')
    return path


def generate_commands(ver_tasks: list[VerificationTask], config_file: str = 'swat.cfg', run_timestamp: Optional[str] = None, no_sa: bool = False, parallel_sa: bool = False, sa_rank_distance: bool = False, sa_no_callback_targets: bool = False, no_sa_slicing: bool = False, no_loop_summaries: bool = False, no_property_precheck: bool = False, no_prepare_classes: bool = False, no_user_facts: bool = False, no_prefer_small_models: bool = False, solver_rlimit: int = 0, cpu_limit_s: Optional[int] = None, search_order: str = 'coverage', sa_no_runtime_exception: bool = False) -> list[VerificationTask]:

    port = 9000
    skipped_ports = []

    # A single timestamp ties a run's per-testcase logs to its results.
    if run_timestamp is None:
        run_timestamp = new_run_timestamp()

    # Debug runs keep a timestamped history per target; normal runs share one run dir.
    is_debug = 'debug' in config_file.lower()

    for ver_task in ver_tasks:
        # Find next available port
        while not is_port_available(port):
            skipped_ports.append(port)
            port += 1

            # Safety check: don't go beyond reasonable port range
            if port > 65535:
                raise RuntimeError("Ran out of available ports! Too many ports occupied.")

        # Extract unique identifier for the target (based on its relative path and the name of the .yml file)
        target_dir = ver_task['file_path'].parent

        # Relative path below the benchmark dir's java/ folder
        rel_target_path = task_rel_dir(ver_task)

        target_name = ver_task['file_path'].stem
        target = rel_target_path / target_name

        # Include category in log dir to avoid collisions when same file has multiple properties
        category_suffix = ver_task['category'].value.replace('.prp', '')
        testcase = f"{target_name}_{category_suffix}"
        if is_debug:
            # runs-debug/<rel>/<testcase>/run_<ts>/logs — grouped per target so a debug
            # session keeps the history of its runs together.
            logging_dir = SCRIPT_DIR / '..' / 'runs-debug' / rel_target_path / testcase / f"run_{run_timestamp}" / 'logs'
        else:
            # runs/run_<ts>/logs/<rel>/<testcase> — all testcases of a run share one run dir.
            logging_dir = run_dir(run_timestamp) / 'logs' / rel_target_path / testcase
        command: Command = {
            'target_dir': target_dir,
            'target': target,
            'log_dir': logging_dir,
            'command': generate_command(ver_task, logging_dir, port=port, config_file=config_file, no_sa=no_sa, parallel_sa=parallel_sa, sa_rank_distance=sa_rank_distance, sa_no_callback_targets=sa_no_callback_targets, no_sa_slicing=no_sa_slicing, no_loop_summaries=no_loop_summaries, no_property_precheck=no_property_precheck, no_prepare_classes=no_prepare_classes, no_user_facts=no_user_facts, no_prefer_small_models=no_prefer_small_models, solver_rlimit=solver_rlimit, cpu_limit_s=cpu_limit_s, search_order=search_order, sa_no_runtime_exception=sa_no_runtime_exception)
        }
        ver_task['command'] = command
        port += 1

    if skipped_ports:
        logger.warning(f"Skipped {len(skipped_ports)} occupied ports during command generation: {skipped_ports[:10]}{'...' if len(skipped_ports) > 10 else ''}")

    return ver_tasks
    
    
if __name__ == "__main__":
    logger.info("Generating commands...")
    task_dir = SCRIPT_DIR.parent / 'sv-benchmarks'
    logger.info(f"Base directory: {task_dir}")
    ver_tasks: list[VerificationTask] = extract_testcases(task_dir)
    logger.info(f"Extracted {len(ver_tasks)} test cases.")
    commands = generate_commands(ver_tasks)
    logger.info(f"Generated {len(commands)} commands.")
    logger.info("\nFirst 3 commands:")
    for i, command in enumerate(commands[:3], 1):
        logger.info(f"\nCommand {i}:\n{pformat(dict(command), width=100)}")