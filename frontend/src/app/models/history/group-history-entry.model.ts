export interface GroupHistoryEntry {
  id: number;
  actorName: string;
  action: string;
  details: string | null;
  createdAt: string;
}
