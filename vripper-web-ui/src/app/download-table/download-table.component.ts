import { BreakpointObserver, Breakpoints } from '@angular/cdk/layout';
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
import { toSignal } from '@angular/core/rxjs-interop';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import { MatCheckboxModule } from '@angular/material/checkbox';
import {
  MatDialog,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatTableModule } from '@angular/material/table';
import { MatTooltipModule } from '@angular/material/tooltip';
import { EMPTY, mergeMap, take } from 'rxjs';
import { map } from 'rxjs/operators';
import {
  ConfirmComponent,
  ConfirmDialogData,
} from '../confirm/confirm.component';
import { Post } from '../domain/post.model';
import { CustomFieldsComponent } from '../custom-fields/custom-fields.component';
import { PostDetailsComponent } from '../post-details/post-details.component';
import { PostContextmenuComponent } from '../post-contextmenu/post-contextmenu.component';
import {
  RenameDialogComponent,
  RenameDialogData,
  RenameDialogResult,
} from '../rename-dialog/rename-dialog.component';
import { HoverPreviewService } from '../hover-preview/hover-preview.service';
import { PostCoverComponent } from '../post-cover/post-cover.component';
import { ApplicationEndpointService } from '../services/application-endpoint.service';
import { PostPreviewService } from '../services/post-preview.service';
import {
  actionStateLabel,
  isActionStateVisible,
  progress,
  statusIcon,
  statusLabel,
  totalFormatter,
} from '../utils/utils';

type PostViewMode = 'TABLE' | 'LIST' | 'GRID';

const POST_VIEW_KEY = 'vripper.posts.view';

function readPostViewMode(): PostViewMode {
  try {
    const value = localStorage.getItem(POST_VIEW_KEY);
    if (value === 'TABLE' || value === 'LIST' || value === 'GRID') {
      return value;
    }
  } catch {
    // Ignore unavailable storage.
  }
  return 'TABLE';
}

type PostQuickFilter =
  | 'ALL'
  | 'ACTIVE'
  | 'DONE'
  | 'AUTOMATION'
  | 'ERROR'
  | 'PAUSED';

@Component({
  selector: 'app-download-table',
  imports: [
    CommonModule,
    OverlayModule,
    PortalModule,
    MatDialogModule,
    MatTableModule,
    MatCheckboxModule,
    MatIconModule,
    MatProgressBarModule,
    MatInputModule,
    MatButtonToggleModule,
    MatTooltipModule,
    PostCoverComponent,
  ],
  templateUrl: './download-table.component.html',
  styleUrls: ['./download-table.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class DownloadTableComponent {
  private readonly endpoint = inject(ApplicationEndpointService);
  private readonly overlayPositionBuilder = inject(OverlayPositionBuilder);
  private readonly overlay = inject(Overlay);
  private readonly dialog = inject(MatDialog);
  private readonly hoverPreview = inject(HoverPreviewService);
  private readonly postPreviewService = inject(PostPreviewService);
  private readonly breakpointObserver = inject(BreakpointObserver);
  private previewRequest = 0;

  selectedPostsChange = output<Post[]>();
  selectedPostChange = output<Post | null>();

  readonly search = signal('');
  readonly quickFilter = signal<PostQuickFilter>('ALL');
  readonly viewMode = signal<PostViewMode>(readPostViewMode());
  readonly selectedIds = signal<ReadonlySet<number>>(new Set());
  readonly displayedColumns = [
    'select',
    'preview',
    'title',
    'prefix',
    'position',
    'progress',
    'status',
    'path',
    'total',
    'hosts',
    'addedOn',
  ];

  readonly columnsToDisplay = toSignal(
    this.breakpointObserver
      .observe([Breakpoints.XSmall, Breakpoints.Small, Breakpoints.Medium])
      .pipe(
        map((result) =>
          result.matches
            ? ['select', 'title', 'prefix', 'position', 'progress', 'status']
            : this.displayedColumns
        )
      ),
    { initialValue: this.displayedColumns }
  );

  readonly filteredPosts = computed(() => {
    const query = this.search().trim().toLowerCase();
    const filter = this.quickFilter();
    return this.endpoint.posts().filter((post) => {
      if (!this.matchesQuery(post, query)) {
        return false;
      }
      switch (filter) {
        case 'ACTIVE':
          return post.status === 'PENDING' || post.status === 'DOWNLOADING';
        case 'DONE':
          return post.status === 'FINISHED';
        case 'ERROR':
          return post.status === 'ERROR';
        case 'PAUSED':
          return post.status === 'STOPPED';
        case 'AUTOMATION':
          return isActionStateVisible(post.actionState);
        default:
          return true;
      }
    });
  });

  readonly selectedPosts = computed(() => {
    const ids = this.selectedIds();
    return this.endpoint.posts().filter((post) => ids.has(post.id));
  });

  readonly allSelected = computed(
    () =>
      this.filteredPosts().length > 0 &&
      this.filteredPosts().every((post) => this.selectedIds().has(post.id))
  );

  readonly someSelected = computed(
    () =>
      this.filteredPosts().some((post) => this.selectedIds().has(post.id)) &&
      !this.allSelected()
  );

  readonly trackById = (_: number, post: Post) => post.id;

  setViewMode(value: string) {
    const mode: PostViewMode =
      value === 'LIST' ? 'LIST' : value === 'GRID' ? 'GRID' : 'TABLE';
    this.viewMode.set(mode);
    try {
      localStorage.setItem(POST_VIEW_KEY, mode);
    } catch {
      // Ignore unavailable storage.
    }
  }

  readonly progress = progress;
  readonly statusIcon = statusIcon;
  readonly statusLabel = statusLabel;
  readonly totalFormatter = totalFormatter;
  readonly actionStateLabel = actionStateLabel;
  readonly isActionStateVisible = isActionStateVisible;

  position(post: Post): number | null {
    return (
      this.endpoint
        .queueState()
        .rank.find((entry) => entry.postEntityId === post.id)?.rank ?? null
    );
  }

  isSelected(post: Post): boolean {
    return this.selectedIds().has(post.id);
  }

  toggleAllRows() {
    if (this.allSelected()) {
      this.updateSelection(new Set());
    } else {
      this.updateSelection(new Set(this.filteredPosts().map((p) => p.id)));
    }
  }

  onSearch(value: string) {
    this.search.set(value);
  }

  onClick(post: Post, event: MouseEvent) {
    if (!event.ctrlKey) {
      this.updateSelection(new Set([post.id]), post);
      return;
    }
    const selected = new Set(this.selectedIds());
    if (selected.has(post.id)) {
      selected.delete(post.id);
    } else {
      selected.add(post.id);
    }
    this.updateSelection(selected, post);
  }

  onRowDoubleClicked(post: Post) {
    this.openDetails(post);
  }

  openDetails(post: Post) {
    this.dialog.open(PostDetailsComponent, {
      data: { postId: post.id },
      maxWidth: '100vw',
      maxHeight: '100vh',
      width: '85vw',
      height: '85vh',
    });
  }

  showPreviews(post: Post, event: MouseEvent) {
    const anchor = event.currentTarget as HTMLElement;
    const token = ++this.previewRequest;
    this.postPreviewService
      .previews(post.id)
      .pipe(take(1))
      .subscribe({
        next: (urls) => {
          if (token !== this.previewRequest) {
            return;
          }
          this.showPreviewItems(anchor, urls);
        },
        error: () => {},
      });
  }

  hidePreviews() {
    this.previewRequest++;
    this.hoverPreview.hide();
  }

  private showPreviewItems(anchor: HTMLElement, previews: string[]) {
    this.hoverPreview.show(
      anchor,
      previews
        .filter((url) => url.trim().length > 0)
        .slice(0, 4)
        .map((url) => ({ url }))
    );
  }

  toggleRow(post: Post) {
    const selected = new Set(this.selectedIds());
    if (selected.has(post.id)) {
      selected.delete(post.id);
    } else {
      selected.add(post.id);
    }
    this.updateSelection(selected, post);
  }

  onContextMenu(mouseEvent: MouseEvent, post: Post) {
    mouseEvent.preventDefault();
    if (!this.selectedIds().has(post.id)) {
      this.updateSelection(new Set([post.id]), post);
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
    const ref: ComponentRef<PostContextmenuComponent> = overlayRef.attach(
      new ComponentPortal(PostContextmenuComponent)
    );
    ref.instance.postValue = post;
    ref.instance.close = () => {
      overlayRef.detach();
      overlayRef.dispose();
      ref.destroy();
    };
    ref.instance.onPostStart = () =>
      this.endpoint.startPosts(this.selectedPosts()).subscribe();
    ref.instance.onPostStop = () =>
      this.endpoint.stopPosts(this.selectedPosts()).subscribe();
    ref.instance.onPostOpenLink = () => window.open(post.url, '_blank');
    ref.instance.onPostDetails = () => this.openDetails(post);
    ref.instance.onPostCustomFields = () =>
      this.dialog.open(CustomFieldsComponent, {
        data: { post },
        maxWidth: '100vw',
        maxHeight: '100vh',
        width: '50vw',
      });
    ref.instance.onPostRename = () => this.rename(post);
    ref.instance.onPostDelete = () => this.deleteSelected();
    ref.instance.onPostRunAction = () =>
      this.endpoint.runPostAction(post.id).subscribe();
    ref.instance.onPostRetryAction = () =>
      this.endpoint.retryPostAction(post.id).subscribe();
    ref.instance.onPostSkipAction = () =>
      this.endpoint.skipPostAction(post.id).subscribe();
    ref.changeDetectorRef.detectChanges();
    overlayRef
      .outsidePointerEvents()
      .pipe(take(1))
      .subscribe(() => ref.instance.close());
  }

  private updateSelection(ids: Set<number>, active: Post | null = null) {
    this.selectedIds.set(ids);
    const selected = this.endpoint.posts().filter((post) => ids.has(post.id));
    this.selectedPostsChange.emit(selected);
    this.selectedPostChange.emit(
      active ?? selected[selected.length - 1] ?? null
    );
  }

  private rename(post: Post) {
    const dialog: MatDialogRef<RenameDialogComponent, RenameDialogResult> =
      this.dialog.open<
        RenameDialogComponent,
        RenameDialogData,
        RenameDialogResult
      >(RenameDialogComponent, {
        data: { postId: post.id, name: post.folderName },
      });
    dialog
      .afterClosed()
      .pipe(
        mergeMap((result) =>
          result ? this.endpoint.renamePost(result) : EMPTY
        )
      )
      .subscribe();
  }

  private deleteSelected() {
    const posts = this.selectedPosts();
    const dialog: MatDialogRef<ConfirmComponent, ConfirmDialogData> =
      this.dialog.open<ConfirmComponent, ConfirmDialogData>(ConfirmComponent, {
        data: {
          message: `Confirm removal of ${posts.length} post${
            posts.length > 1 ? 's' : ''
          }`,
          optionLabel: 'Also delete the downloaded images from disk',
          confirmCallback: (deleteImages) =>
            this.endpoint
              .deletePosts(posts, deleteImages)
              .subscribe(() => dialog.close()),
        },
      });
  }

  private matchesQuery(post: Post, query: string): boolean {
    if (!query) {
      return true;
    }
    return [
      post.postTitle,
      post.threadTitle,
      String(post.postId),
      String(post.threadId),
      post.hosts?.join(' ') ?? '',
      post.status,
      post.actionState,
      post.downloadFolder,
    ].some((value) => value?.toLowerCase().includes(query));
  }
}
