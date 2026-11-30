export interface Log {
  sequence: number;
  timestamp: string;
  threadName: string;
  loggerName: string;
  levelString: string;
  formattedMessage: string;
  throwable: string;
  threadId: number | null;
  postId: number | null;
}
