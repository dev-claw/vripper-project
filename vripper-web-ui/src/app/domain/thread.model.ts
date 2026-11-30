export interface Thread {
  id: number;
  title: string;
  link: string;
  threadId: number;
  total: number;
  forumId: number;
  forum: string;
  prefixId: string;
  starter: string;
  starterId: number;
  created: string;
  lastPost: string;
  lastPostId: number;
  lastPoster: string;
  replyCount: number;
  views: number;
  open: boolean;
  sticky: boolean;
  newestPostId: number;
}
