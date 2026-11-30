export type TaskStatus = 'WAITING' | 'RUNNING' | 'SUCCESS' | 'WARNING' | 'FAILURE';

export interface Task {
  id: number;
  postEntityId: number | null;
  name: string;
  taskCategory: string;
  description: string;
  status: TaskStatus;
  result: string;
  createdAt: string;
  updatedAt: string;
}
