// Module:    TaskLifecycleBuggy
// Purpose:   Mutation test — removed retry guard from redistribute allows
//            redistribution even when retries are exhausted, violating
//            the terminal absorption property.
// ADR:       ADR-0022 (Formal Verification Tooling)
// Expected:  Dafny verifier MUST detect the contract violation (exit != 0).
//
// Mutation:  ApplyTransition does NOT check retryCount >= maxRetries for
//            Redistribute, but postcondition still requires that
//            effectively terminal states produce None.

datatype TaskState =
  | Pending | Assigned | Running | Waiting
  | Checkpointed | Completed | Failed | Cancelled

datatype Transition =
  | Assign | Start | Suspend | Checkpoint | Fail
  | Signal | WaitFail | AssignFail | Resume | Complete
  | CheckpointFail | Redistribute | Cancel

function IsTerminal(state: TaskState): bool
{
  state.Completed? || state.Cancelled?
}

function IsEffectivelyTerminal(state: TaskState, retryCount: nat, maxRetries: nat): bool
{
  IsTerminal(state) || (state.Failed? && retryCount >= maxRetries)
}

datatype Option<T> = None | Some(value: T)

function TransitionTarget(from: TaskState, transition: Transition): Option<TaskState>
{
  match (from, transition)
    case (Pending, Assign)            => Some(Assigned)
    case (Assigned, Start)            => Some(Running)
    case (Running, Suspend)           => Some(Waiting)
    case (Running, Checkpoint)        => Some(Checkpointed)
    case (Running, Fail)              => Some(Failed)
    case (Waiting, Signal)            => Some(Running)
    case (Waiting, WaitFail)          => Some(Failed)
    case (Assigned, AssignFail)       => Some(Failed)
    case (Checkpointed, Resume)       => Some(Running)
    case (Checkpointed, Complete)     => Some(Completed)
    case (Checkpointed, CheckpointFail) => Some(Failed)
    case (Failed, Redistribute)       => Some(Assigned)
    case (_, Cancel)                  => if !IsTerminal(from) then Some(Cancelled) else None
    case _                            => None
}

// BUG: Missing retry guard on Redistribute.
// The method allows redistribution even when retryCount >= maxRetries,
// but the postcondition requires effectively terminal states to produce None.
method ApplyTransition(
  currentState: TaskState,
  transition: Transition,
  retryCount: nat,
  maxRetries: nat
) returns (result: Option<TaskState>)
  ensures IsEffectivelyTerminal(currentState, retryCount, maxRetries) ==> result.None?
  ensures result.Some? ==> TransitionTarget(currentState, transition).Some?
  ensures result.Some? ==> result.value == TransitionTarget(currentState, transition).value
{
  if IsTerminal(currentState) {
    return None;
  }

  // BUG: retry guard removed — should check retryCount >= maxRetries
  // for Redistribute transitions, but we skip it entirely.
  // This allows Failed + Redistribute even when retries are exhausted,
  // which violates the IsEffectivelyTerminal postcondition.

  var target := TransitionTarget(currentState, transition);
  return target;
}

method Main()
{
  print "=== TaskLifecycleBuggy ===\n";
  // BUG: This would incorrectly return Some(Assigned) when retries exhausted
  var r := ApplyTransition(Failed, Redistribute, 3, 3);
  print "Failed + Redistribute (retry 3/3) = ", r, " (BUG: should be None)\n";
}
