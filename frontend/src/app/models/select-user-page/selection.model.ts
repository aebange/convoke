import {GroupMember} from '../groups/group.models';

export type SelectionStep = 'roster' | 'add' | 'confirm';

export type SelectionCandidate =
  | { kind: 'existing'; member: GroupMember }
  | { kind: 'draft'; displayName: string; timeZone: string };
