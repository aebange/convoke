export interface CreateGroupRequest {
  name: string;
  password: string;
  adminPassphrase: string;
  memberNames: string[];
}

export interface CreateMemberRequest {
  displayName: string;
}

export interface GroupMember {
  id: number;
  groupId: number;
  displayName: string;
  avatar: string;
  createdAt: string;
}

export interface GroupDetail {
  id: number;
  name: string;
  createdAt: string;
  members?: GroupMember[];
}
