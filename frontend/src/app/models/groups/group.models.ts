export interface CreateGroupMemberRequest {
  displayName: string;
  timeZone: string;
}

export interface CreateGroupRequest {
  name: string;
  password: string;
  adminPassphrase: string;
  members: CreateGroupMemberRequest[];
}

export interface CreateMemberRequest {
  displayName: string;
  timeZone: string;
}

export interface AdminActionRequest {
  adminPassphrase: string;
  actorMemberId: number;
}

export interface RenameGroupRequest extends AdminActionRequest {
  newName: string;
}

export interface ChangeGroupPasswordRequest extends AdminActionRequest {
  newPassword: string;
}

export interface ChangeAdminPassphraseRequest extends AdminActionRequest {
  newAdminPassphrase: string;
}

export interface AdminCreateMemberRequest extends AdminActionRequest {
  displayName: string;
  timeZone: string;
}

export interface GroupMember {
  id: number;
  groupId: number;
  displayName: string;
  avatar: string;
  timeZone: string;
  createdAt: string;
}

export interface ActiveMember {
  id: number;
  groupId: number;
  displayName: string;
  timeZone: string;
}

export interface GroupDetail {
  id: number;
  name: string;
  createdAt: string;
  members?: GroupMember[];
}
