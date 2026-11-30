import { CommonModule } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  signal,
} from '@angular/core';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatInputModule } from '@angular/material/input';
import { MatTableModule } from '@angular/material/table';
import { Log } from '../domain/log.model';
import { ApplicationEndpointService } from '../services/application-endpoint.service';

type LogQuickFilter = 'ALL' | 'ERRORS' | 'WARNINGS' | 'INFO' | 'DEBUG';

@Component({
  selector: 'app-log-table',
  imports: [
    CommonModule,
    MatInputModule,
    MatButtonToggleModule,
    MatTableModule,
  ],
  templateUrl: './log-table.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class LogTableComponent {
  private readonly endpoint = inject(ApplicationEndpointService);

  readonly search = signal('');
  readonly quickFilter = signal<LogQuickFilter>('ALL');
  readonly displayedColumns = [
    'timestamp',
    'threadName',
    'loggerName',
    'levelString',
    'formattedMessage',
  ];

  readonly filteredLogs = computed(() => {
    const query = this.search().trim().toLowerCase();
    const filter = this.quickFilter();
    return this.endpoint.logs().filter((log) => {
      if (!this.matchesQuery(log, query) || !this.matchesFilter(log, filter)) {
        return false;
      }
      return true;
    });
  });

  onSearch(value: string) {
    this.search.set(value);
  }

  private matchesQuery(log: Log, query: string): boolean {
    if (!query) {
      return true;
    }
    return [
      log.formattedMessage,
      log.loggerName,
      log.threadName,
      log.levelString,
    ].some((value) => value?.toLowerCase().includes(query));
  }

  private matchesFilter(log: Log, filter: LogQuickFilter): boolean {
    switch (filter) {
      case 'ERRORS':
        return log.levelString === 'ERROR';
      case 'WARNINGS':
        return log.levelString === 'WARN';
      case 'INFO':
        return log.levelString === 'INFO';
      case 'DEBUG':
        return log.levelString === 'DEBUG' || log.levelString === 'TRACE';
      default:
        return true;
    }
  }
}
