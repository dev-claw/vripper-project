export interface CustomField {
  name: string;
  value: string;
}

export type ActionState =
  | 'NONE'
  | 'AWAITING_REVIEW'
  | 'READY'
  | 'RUNNING'
  | 'DONE'
  | 'FAILED'
  | 'SKIPPED';

export interface Post {
  id: number;
  postId: number;
  threadId: number;
  postTitle: string;
  threadTitle: string;
  forum: string;
  prefixId: string;
  url: string;
  token: string;
  total: number;
  hosts: string[];
  downloadDirectory: string;
  addedOn: string;
  folderName: string;
  status: string;
  done: number;
  size: number;
  downloaded: number;
  previews: string[];
  resolvedNames: string[];
  customFields: CustomField[];
  actionState: ActionState;
  actionError: string;
  missingFields: string[];
  author: string;
  userId: number;
  postDate: string;
  edited: string;
  downloadFolder: string;
}
