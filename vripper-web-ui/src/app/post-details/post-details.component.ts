import {
  ChangeDetectionStrategy,
  ChangeDetectorRef,
  Component,
  computed,
  DestroyRef,
  effect,
  inject,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatButtonToggleModule } from '@angular/material/button-toggle';
import {
  MAT_DIALOG_DATA,
  MatDialog,
  MatDialogModule,
} from '@angular/material/dialog';
import { MatDividerModule } from '@angular/material/divider';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatTooltipModule } from '@angular/material/tooltip';
import { CustomField, Post } from '../domain/post.model';
import { Image } from '../domain/image.model';
import { ImageViewerComponent } from '../image-viewer/image-viewer.component';
import { ApplicationEndpointService } from '../services/application-endpoint.service';
import {
  actionStateLabel,
  progress,
  statusIcon,
  statusLabel,
  totalFormatter,
} from '../utils/utils';

export interface PostDetailsDialogData {
  postId: number;
}

type OverviewLayout = 'GRID' | 'LIST';

const OVERVIEW_LAYOUT_KEY = 'vripper.overview.layout';

function readOverviewLayout(): OverviewLayout {
  try {
    const value = localStorage.getItem(OVERVIEW_LAYOUT_KEY);
    if (value === 'GRID' || value === 'LIST') {
      return value;
    }
  } catch {
    // Ignore unavailable storage.
  }
  return 'GRID';
}

@Component({
  selector: 'app-post-details',
  imports: [
    MatButtonModule,
    MatButtonToggleModule,
    MatDialogModule,
    MatDividerModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatProgressBarModule,
    MatTooltipModule,
  ],
  templateUrl: './post-details.component.html',
  styleUrls: ['./post-details.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class PostDetailsComponent {
  private readonly endpoint = inject(ApplicationEndpointService);
  private readonly dialog = inject(MatDialog);
  private readonly destroyRef = inject(DestroyRef);
  private readonly cdr = inject(ChangeDetectorRef);
  private fieldsSignature = '';
  readonly data = inject<PostDetailsDialogData>(MAT_DIALOG_DATA);

  readonly post = computed(
    () =>
      this.endpoint.posts().find((post) => post.id === this.data.postId) ?? null
  );
  readonly layout = signal<OverviewLayout>(readOverviewLayout());
  readonly customFieldsText = signal('');

  setLayout(value: string) {
    const layout: OverviewLayout = value === 'LIST' ? 'LIST' : 'GRID';
    this.layout.set(layout);
    try {
      localStorage.setItem(OVERVIEW_LAYOUT_KEY, layout);
    } catch {
      // Ignore unavailable storage.
    }
  }
  readonly images = signal<Image[]>([]);
  readonly orderedImages = computed(() =>
    [...this.images()].sort((a, b) => a.index - b.index)
  );

  readonly statusLabel = statusLabel;
  readonly statusIcon = statusIcon;
  readonly progress = progress;
  readonly totalFormatter = totalFormatter;
  readonly actionStateLabel = actionStateLabel;

  position(post: Post): number | null {
    return (
      this.endpoint
        .queueState()
        .rank.find((entry) => entry.postEntityId === post.id)?.rank ?? null
    );
  }

  constructor() {
    this.endpoint
      .postImages$(this.data.postId)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((batch) => this.mergeImages(batch));
    effect(() => {
      const signature = (this.post()?.customFields ?? [])
        .map((field) => `${field.name}=${field.value}`)
        .join('\n');
      if (signature !== this.fieldsSignature) {
        this.fieldsSignature = signature;
        this.customFieldsText.set(signature);
      }
    });
  }

  private mergeImages(batch: Image[]) {
    if (batch.length === 0) {
      return;
    }
    this.images.update((current) => {
      const byKey = new Map(
        current.map((image) => [this.imageKey(image), image])
      );
      batch.forEach((image) => byKey.set(this.imageKey(image), image));
      return [...byKey.values()];
    });
    this.cdr.detectChanges();
  }

  private imageKey(image: Image): number | string {
    return image.id > 0 ? image.id : image.url;
  }

  start() {
    const post = this.post();
    if (post) {
      this.endpoint.startPosts([post]).subscribe();
    }
  }

  stop() {
    const post = this.post();
    if (post) {
      this.endpoint.stopPosts([post]).subscribe();
    }
  }

  saveFields() {
    const post = this.post();
    if (!post) {
      return;
    }
    const customFields: CustomField[] = this.customFieldsText()
      .split('\n')
      .map((line) => line.trim())
      .filter((line) => line.includes('='))
      .map((line) => {
        const [name, ...value] = line.split('=');
        return { name: name.trim(), value: value.join('=').trim() };
      })
      .filter((field) => field.name.length > 0);
    this.endpoint.updateCustomFields(post.id, customFields).subscribe();
  }

  runAction() {
    const post = this.post();
    if (post) {
      this.endpoint.runPostAction(post.id).subscribe();
    }
  }

  retryAction() {
    const post = this.post();
    if (post) {
      this.endpoint.retryPostAction(post.id).subscribe();
    }
  }

  skipAction() {
    const post = this.post();
    if (post) {
      this.endpoint.skipPostAction(post.id).subscribe();
    }
  }

  openImage(image: Image) {
    const images = this.orderedImages();
    const index = images.findIndex((candidate) =>
      image.id > 0 ? candidate.id === image.id : candidate.url === image.url
    );
    this.dialog.open(ImageViewerComponent, {
      data: { postId: this.data.postId, index: Math.max(0, index) },
      backdropClass: 'image-lightbox-backdrop',
      panelClass: 'image-lightbox-panel',
      maxWidth: '100vw',
      maxHeight: '100vh',
      width: '100vw',
      height: '100vh',
    });
  }


  remaining(image: Image): number {
    if (image.status === 'FINISHED') {
      return 0;
    }
    if (image.status === 'DOWNLOADING') {
      return 100 - progress(image.downloaded, image.size);
    }
    return 100;
  }

  actionState(post: Post) {
    return this.actionStateLabel(post.actionState) || 'None';
  }
}
