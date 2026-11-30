import { BreakpointObserver, Breakpoints } from '@angular/cdk/layout';
import { ChangeDetectionStrategy, Component, inject, input, output } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog, MatDialogModule } from '@angular/material/dialog';
import { MatDividerModule } from '@angular/material/divider';
import { MatIconModule } from '@angular/material/icon';
import { MatToolbarModule } from '@angular/material/toolbar';
import { MatTooltipModule } from '@angular/material/tooltip';
import { map } from 'rxjs/operators';
import { ScanComponent } from '../scan/scan.component';

@Component({
  selector: 'app-toolbar',
  imports: [
    MatButtonModule,
    MatIconModule,
    MatToolbarModule,
    MatTooltipModule,
    MatDialogModule,
    MatDividerModule,
  ],
  templateUrl: './toolbar.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class ToolbarComponent {
  selectedTab = input.required<number>();
  disableSelected = input.required<boolean>();

  links = output<string>();
  startSelected = output<void>();
  stopSelected = output<void>();
  deleteSelected = output<void>();
  renameSelected = output<void>();
  clearDownload = output<void>();
  clearLogs = output<void>();
  clearThreads = output<void>();
  clearSubscriptions = output<void>();
  refreshSubscriptions = output<void>();
  startDownload = output<void>();
  stopDownload = output<void>();
  settings = output<void>();
  about = output<void>();

  private readonly breakpointObserver = inject(BreakpointObserver);
  private readonly dialog = inject(MatDialog);

  readonly handsetPortrait = toSignal(
    this.breakpointObserver
      .observe(Breakpoints.HandsetPortrait)
      .pipe(map((result) => result.matches)),
    { initialValue: false }
  );

  openScanDialog() {
    this.dialog
      .open<ScanComponent, never, string>(ScanComponent, {
        maxWidth: '100vw',
        maxHeight: '100vh',
      })
      .afterClosed()
      .subscribe((value) => {
        if (value) {
          this.links.emit(value);
        }
      });
  }
}
