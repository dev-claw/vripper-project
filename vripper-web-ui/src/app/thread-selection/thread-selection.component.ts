import { CommonModule } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  signal,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import {
  MAT_DIALOG_DATA,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import { MatTableModule } from '@angular/material/table';
import { finalize } from 'rxjs';
import { PostItem } from '../domain/post-item.model';
import { ApplicationEndpointService } from '../services/application-endpoint.service';

export interface ThreadDialogData {
  threadId: number;
}

@Component({
  selector: 'app-thread-selection',
  imports: [
    CommonModule,
    MatButtonModule,
    MatDialogModule,
    MatCheckboxModule,
    MatTableModule,
  ],
  templateUrl: './thread-selection.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class ThreadSelectionComponent {
  private readonly endpoint = inject(ApplicationEndpointService);
  readonly data = inject<ThreadDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject(MatDialogRef<ThreadSelectionComponent>);

  readonly displayedColumns = ['number', 'title', 'prefix', 'url', 'hosts'];
  readonly loading = signal(true);
  readonly selectedUrls = signal<ReadonlySet<string>>(new Set());

  readonly posts = toSignal(
    this.endpoint.getThreadPosts(this.data.threadId).pipe(
      finalize(() => this.loading.set(false))
    ),
    { initialValue: [] as PostItem[] }
  );

  readonly selectedPosts = computed(() => {
    const urls = this.selectedUrls();
    return this.posts().filter((post) => urls.has(post.url));
  });

  readonly allSelected = computed(
    () =>
      this.posts().length > 0 &&
      this.posts().every((post) => this.selectedUrls().has(post.url))
  );

  readonly someSelected = computed(
    () =>
      this.posts().some((post) => this.selectedUrls().has(post.url)) &&
      !this.allSelected()
  );

  isSelected(post: PostItem): boolean {
    return this.selectedUrls().has(post.url);
  }

  toggleAllRows() {
    if (this.allSelected()) {
      this.selectedUrls.set(new Set());
    } else {
      this.selectedUrls.set(new Set(this.posts().map((post) => post.url)));
    }
  }

  onClick(post: PostItem, event: MouseEvent) {
    const selected = new Set(this.selectedUrls());
    if (!event.ctrlKey) {
      selected.clear();
    }
    if (selected.has(post.url)) {
      selected.delete(post.url);
    } else {
      selected.add(post.url);
    }
    this.selectedUrls.set(selected);
  }

  onRowDoubleClicked(post: PostItem) {
    this.download([post]);
  }

  downloadSelected() {
    this.download(this.selectedPosts());
  }

  private download(items: PostItem[]) {
    this.endpoint.download(items).subscribe(() => this.dialogRef.close());
  }
}
