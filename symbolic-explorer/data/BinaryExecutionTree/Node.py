from __future__ import annotations

from typing import Literal, Union

from data.BinaryExecutionTree.Leaf import Leaf
from data.trace.Branch import Branch, PositionedState
from data.trace.Input import Input
from data.trace.Special import Special, CLINIT, CLINIT_END
from data.trace.UF import UF

GLOBAL_IID = 0  # Global unique identifier for nodes

# How dfs names a branch in a candidate's identity: its key, or ('id', iid) if it has none.
BranchName = Union[str, tuple[str, int]]
# A candidate's identity (see dfs): the sig of the relevant decisions above it, and its name.
Ident = tuple[int, BranchName]

class Node:
    """
    Represents a node in a binary execution tree.

    This class is used to create a tree structure where each node represents a decision point
    in the execution flow. It can branch into two directions (branched and skipped) based on 
    certain conditions. The tree can consist of `Node` objects and `Leaf` objects, with `Leaf` 
    representing the end of a branch.

    Attributes:
        parent (Node): The parent node in the tree.
        branched (Node): The child node representing the branch taken.
        skipped (Node): The child node representing the branch not taken.
        inputs (any): The inputs associated with this node.
        gid (int): A unique global identifier for the node.
        constraint (dict): A dictionary to hold constraints related to the node.
        id (any): The ID of the branch.
        trace_id (any): The trace ID of the branch.
        kind (str): The type of the node, either 'Special' or 'Branch'.
        inst (str): For 'Special' nodes, the instruction that produced the marker
            (e.g. '...instruction.CLINIT'); None for 'Branch' nodes.

    Raises:
        ValueError: If no trace element is given, indicating that the node cannot be created.
    """

    # Defaults of the per-node flags, also for nodes built with Node.__new__ (tests).
    kind: Literal["Branch", "Special"] = "Branch"
    inst: str | None = None  # only for 'Special' nodes: the marker's instruction (e.g. CLINIT)
    concrete_only: bool = False  # recorded only to keep the SA walk in step, see Branch
    # For 'Branch' nodes, from the trace (the same on every trace through the node, since its path
    # is the same): its key, the frame stack change since the previous branch, and the loop-head
    # states reached since then with their positions (Tree.register_loop_states).
    key: str | None = None
    pops: int = 0
    pushes: tuple[str | None, ...] = ()
    loop_states: tuple[PositionedState, ...] = ()
    # In a callback from library code, or in SWAT's own helper code: no counterpart in the SA graph
    callback: bool = False
    choice: bool = False  # added by the executor to enumerate an operand's values: not in the SA graph
    merged: bool = False  # merged by a loop summary on every trace through it: not a decision
    merged_conditional: bool = False  # ... only if the loop's other effects are irrelevant (see dfs)
    user_fact: str | None = None  # a hand-written irrelevance fact covers it: not a decision
    # Whether some trace threw an exception the SA graph does not model right before this node
    # (an UNMODELLED_EXCEPTION marker, which is not a node of its own, see Tree.structural), or
    # ran a method the executor left uninstrumented (an UNTRACKED_CODE marker, handled the same).
    unmodelled_exception: bool = False
    # Set by dfs (see there): whether the last walk took this branch for no decision (sliced or
    # merged), whether a sliced branch turned out relevant for good, and the candidate identity
    # (the sig of the relevant decisions above it, and its key).
    sliced: bool = False
    poisoned: bool = False
    ident: Ident | None = None
    # Whether a run below this node ended with an uncaught exception (Database.mark_last_leaf_abnormal)
    abnormal_below: bool = False
    # Set by StrategyService.collect_query: whether the query for this branch left out the
    # constraints of sliced branches.
    sliced_query: bool = False
    # The number of branches above this node on its path, once StrategyService.depth computed it
    depth_cache: int | None = None

    def __init__(self, parent: Node | None, branch: Branch | Special, inputs: list[Input], ufs: list[UF]) -> None:
        """
        Initializes a new instance of the Node class for one trace element. Its children are left
        unset; Tree links the nodes of a trace into a path.

        Args:
            parent (Node): The parent node of this node.
            branch (Branch | Special): The trace element this node stands for.
            inputs (any): The inputs associated with this node.
            ufs (any): The UFs associated with this node.
        """
        global GLOBAL_IID
        if branch is None:
            raise ValueError(f'Cannot create Node with no branch!')
        self.parent: Node | None = parent
        # The subtrees after the branch was taken and not taken; None: that side is unexplored.
        self.branched: Node | Leaf | None = None
        self.skipped: Node | Leaf | None = None
        self.inputs: list[Input] = inputs
        self.ufs: list[UF] = ufs
        self.gid: int = GLOBAL_IID  # Assign a unique global identifier
        GLOBAL_IID += 1
        # The branch's constraint (SMT-LIB) per trace id that went through it
        self.constraint: dict[str, str] = {}
        self.id: int = branch.id
        self.trace_id: str = branch.trace_id

        if isinstance(branch, Special):
            self.kind = "Special"
            self.inst = branch.inst
        else:
            self.concrete_only = branch.concrete_only
            self.key = branch.key
            self.pops = branch.pops
            self.pushes = branch.pushes
            self.callback = branch.callback
            self.choice = branch.choice
            self.merged = branch.merged
            self.merged_conditional = branch.merged_conditional
            self.user_fact = branch.user_fact
            self.loop_states = branch.positioned_loop_states
            self.constraint[branch.trace_id] = branch.constraint

    def is_clinit_start(self) -> bool:
        """
        Checks whether this node marks the beginning of a static initializer (<clinit>).

        Returns:
            bool: True if this is the CLINIT marker of a static initializer.
        """
        return self.kind == "Special" and self.inst == CLINIT

    def is_clinit_end(self) -> bool:
        """
        Checks whether this node marks the end of a static initializer (<clinit>).

        Returns:
            bool: True if this is the INVOKECLINIT_END marker of a static initializer.
        """
        return self.kind == "Special" and self.inst == CLINIT_END

    def __str__(self) -> str:
        """
        Returns a string representation of the node.

        Returns:
            str: A string representation of the node.
        """
        return f'Node({self.id}) -> Branched: {self.branched}, Skipped: {self.skipped}'