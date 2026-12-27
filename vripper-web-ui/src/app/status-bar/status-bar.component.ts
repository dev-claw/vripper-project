import { BreakpointObserver, Breakpoints } from '@angular/cdk/layout';
import { CommonModule } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatDividerModule } from '@angular/material/divider';
import { map } from 'rxjs/operators';
import { ApplicationEndpointService } from '../services/application-endpoint.service';
import { formatBytes } from '../utils/utils';

@Component({
  selector: 'app-status-bar',
  imports: [CommonModule, MatDividerModule],
  templateUrl: './status-bar.component.html',
  styleUrls: ['./status-bar.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class StatusBarComponent {
  private readonly endpoint = inject(ApplicationEndpointService);
  private readonly breakpointObserver = inject(BreakpointObserver);

  readonly handsetPortrait = toSignal(
    this.breakpointObserver
      .observe(Breakpoints.HandsetPortrait)
      .pipe(map((result) => result.matches)),
    { initialValue: false }
  );
  readonly queueProgress = this.endpoint.queueProgress;
  readonly downloadSpeed = this.endpoint.downloadSpeed;
  readonly vgUsername = this.endpoint.vgUsername;
  readonly errorCount = this.endpoint.errorCount;
  readonly tasksRunning = this.endpoint.tasksRunning;
  readonly speedText = computed(
    () => `${formatBytes(this.downloadSpeed().speed)}/s`
  );
  readonly runningTask = computed(() =>
    this.endpoint.tasks().find((task) => task.status === 'RUNNING')
  );
}
