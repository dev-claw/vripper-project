import { CommonModule } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  signal,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatTableModule } from '@angular/material/table';
import { MatTooltipModule } from '@angular/material/tooltip';
import { Task } from '../domain/task.model';
import { ApplicationEndpointService } from '../services/application-endpoint.service';

type TaskQuickFilter = 'ALL' | 'ACTIVE' | 'SUCCESS' | 'ISSUES';

@Component({
  selector: 'app-tasks',
  imports: [
    CommonModule,
    MatButtonModule,
    MatButtonToggleModule,
    MatIconModule,
    MatInputModule,
    MatTableModule,
    MatTooltipModule,
  ],
  templateUrl: './tasks.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class TasksComponent {
  private readonly endpoint = inject(ApplicationEndpointService);

  readonly search = signal('');
  readonly quickFilter = signal<TaskQuickFilter>('ALL');
  readonly displayedColumns = [
    'name',
    'taskCategory',
    'status',
    'description',
    'result',
    'updatedAt',
    'actions',
  ];

  readonly filteredTasks = computed(() => {
    const query = this.search().trim().toLowerCase();
    const filter = this.quickFilter();
    return this.endpoint.tasks().filter((task) => {
      if (!this.matchesQuery(task, query) || !this.matchesFilter(task, filter)) {
        return false;
      }
      return true;
    });
  });

  onSearch(value: string) {
    this.search.set(value);
  }

  clear() {
    this.endpoint.clearTasks().subscribe(() => this.endpoint.tasks.set([]));
  }

  dismiss(task: Task) {
    this.endpoint
      .dismissTask(task.id)
      .subscribe(() =>
        this.endpoint.tasks.update((tasks) =>
          tasks.filter((candidate) => candidate.id !== task.id)
        )
      );
  }

  private matchesQuery(task: Task, query: string): boolean {
    if (!query) {
      return true;
    }
    return [
      task.name,
      task.description,
      task.taskCategory,
      task.status,
      task.result,
    ].some((value) => value?.toLowerCase().includes(query));
  }

  private matchesFilter(task: Task, filter: TaskQuickFilter): boolean {
    switch (filter) {
      case 'ACTIVE':
        return task.status === 'WAITING' || task.status === 'RUNNING';
      case 'SUCCESS':
        return task.status === 'SUCCESS';
      case 'ISSUES':
        return task.status === 'WARNING' || task.status === 'FAILURE';
      default:
        return true;
    }
  }
}
