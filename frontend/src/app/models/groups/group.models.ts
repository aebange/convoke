export interface CreateGroupRequest {
  name: string;
  password: string;
  adminPassphrase: string;
  memberNames: string[];
}

export interface CreateMemberRequest {
  displayName: string;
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
}

export interface GroupMember {
  id: number;
  groupId: number;
  displayName: string;
  avatar: string;
  createdAt: string;
}

export interface ActiveMember {
  id: number;
  groupId: number;
  displayName: string;
}

export interface GroupDetail {
  id: number;
  name: string;
  createdAt: string;
  members?: GroupMember[];
}
