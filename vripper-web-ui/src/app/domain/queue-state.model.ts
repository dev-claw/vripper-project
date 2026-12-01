export interface QueueRank {
  postEntityId: number;
  rank: number;
}

export class QueueState {
  constructor(
    public running: number,
    public remaining: number,
    public rank: QueueRank[] = []
  ) {}
}
