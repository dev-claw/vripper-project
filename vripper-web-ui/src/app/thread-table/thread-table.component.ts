import {
  Overlay,
  OverlayModule,
  OverlayPositionBuilder,
} from '@angular/cdk/overlay';
import { ComponentPortal, PortalModule } from '@angular/cdk/portal';
import { CommonModule } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  ComponentRef,
  computed,
  inject,
  output,
  signal,
} from '@angular/core';
import { MatCheckboxModule } from '@angular/material/checkbox';
import {
  MatDialog,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatTableModule } from '@angular/material/table';
import { take } from 'rxjs';
import {
  ConfirmComponent,
  ConfirmDialogData,
} from '../confirm/confirm.component';
import { Thread } from '../domain/thread.model';
import { ApplicationEndpointService } from '../services/application-endpoint.service';
import { ThreadContextmenuComponent } from '../thread-contextmenu/thread-contextmenu.component';
import {
  ThreadDialogData,
  ThreadSelectionComponent,
} from '../thread-selection/thread-selection.component';

@Component({
  selector: 'app-thread-table',
  imports: [
    CommonModule,
    OverlayModule,
    PortalModule,
    MatDialogModule,
    MatCheckboxModule,
    MatIconModule,
    MatInputModule,
    MatTableModule,
  ],
  templateUrl: './thread-table.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class ThreadTableComponent {
  private readonly endpoint = inject(ApplicationEndpointService);
  private readonly overlayPositionBuilder = inject(OverlayPositionBuilder);
  private readonly overlay = inject(Overlay);
  private readonly dialog = inject(MatDialog);

  readonly selectedChange = output<Thread[]>();
  readonly search = signal('');
  readonly selectedIds = signal<ReadonlySet<number>>(new Set());
  readonly displayedColumns = [
    'title',
    'link',
    'total',
    'forum',
    'prefix',
    'starter',
    'lastPost',
    'lastPoster',
    'replyCount',
    'views',
  ];

  readonly filteredThreads = computed(() => {
    const query = this.search().trim().toLowerCase();
    return this.endpoint.threads().filter((thread) => {
      if (!query) {
        return true;
      }
      return [
        thread.title,
        thread.link,
        String(thread.threadId),
        thread.forum,
        thread.prefixId,
        thread.starter,
        thread.lastPoster,
      ].some((value) => value?.toLowerCase().includes(query));
    });
  });

  readonly selectedThreads = computed(() => {
    const ids = this.selectedIds();
    return this.endpoint.threads().filter((thread) => ids.has(thread.threadId));
  });

  readonly allSelected = computed(
    () =>
      this.filteredThreads().length > 0 &&
      this.filteredThreads().every((thread) =>
        this.selectedIds().has(thread.threadId)
      )
  );

  readonly someSelected = computed(
    () =>
      this.filteredThreads().some((thread) =>
        this.selectedIds().has(thread.threadId)
      ) && !this.allSelected()
  );

  isSelected(thread: Thread): boolean {
    return this.selectedIds().has(thread.threadId);
  }

  onSearch(value: string) {
    this.search.set(value);
  }

  onClick(thread: Thread, event: MouseEvent) {
    if (!event.ctrlKey) {
      this.updateSelection(new Set([thread.threadId]));
      return;
    }
    const selected = new Set(this.selectedIds());
    if (selected.has(thread.threadId)) {
      selected.delete(thread.threadId);
    } else {
      selected.add(thread.threadId);
    }
    this.updateSelection(selected);
  }

  toggleAllRows() {
    if (this.allSelected()) {
      this.updateSelection(new Set());
    } else {
      this.updateSelection(
        new Set(this.filteredThreads().map((thread) => thread.threadId))
      );
    }
  }

  onRowDoubleClicked(thread: Thread) {
    this.openSelection(thread);
  }

  onContextMenu(mouseEvent: MouseEvent, thread: Thread) {
    mouseEvent.preventDefault();
    if (!this.selectedIds().has(thread.threadId)) {
      this.updateSelection(new Set([thread.threadId]));
    }
    const positionStrategy = this.overlayPositionBuilder
      .flexibleConnectedTo({ x: mouseEvent.x, y: mouseEvent.y })
      .withPush(true)
      .withGrowAfterOpen(true)
      .withPositions([
        {
          originX: 'start',
          originY: 'bottom',
          overlayX: 'start',
          overlayY: 'top',
        },
        {
          originX: 'start',
          originY: 'top',
          overlayX: 'start',
          overlayY: 'bottom',
        },
      ]);
    const overlayRef = this.overlay.create({ positionStrategy });
    const ref: ComponentRef<ThreadContextmenuComponent> = overlayRef.attach(
      new ComponentPortal(ThreadContextmenuComponent)
    );
    ref.instance.thread = thread;
    ref.instance.close = () => {
      overlayRef.detach();
      overlayRef.dispose();
      ref.destroy();
    };
    ref.instance.onThreadSelection = () => this.openSelection(thread);
    ref.instance.onThreadOpenLink = () => window.open(thread.link, '_blank');
    ref.instance.onThreadDelete = () => this.deleteSelected();
    ref.changeDetectorRef.detectChanges();
    overlayRef
      .outsidePointerEvents()
      .pipe(take(1))
      .subscribe(() => ref.instance.close());
  }

  private updateSelection(ids: Set<number>) {
    this.selectedIds.set(ids);
    this.selectedChange.emit(
      this.endpoint
        .threads()
        .filter((thread) => ids.has(thread.threadId))
    );
  }

  private openSelection(thread: Thread) {
    const data: ThreadDialogData = { threadId: thread.threadId };
    this.dialog.open(ThreadSelectionComponent, {
      data,
      maxWidth: '100vw',
      maxHeight: '100vh',
      width: '80vw',
      height: '80vh',
    });
  }

  private deleteSelected() {
    const threads = this.selectedThreads();
    const dialog: MatDialogRef<ConfirmComponent, ConfirmDialogData> =
      this.dialog.open<ConfirmComponent, ConfirmDialogData>(ConfirmComponent, {
        data: {
          message: `Confirm removal of ${threads.length} thread${
            threads.length > 1 ? 's' : ''
          }`,
          confirmCallback: () =>
            this.endpoint
              .deleteThreads(threads)
              .subscribe(() => dialog.close()),
        },
      });
  }
}
