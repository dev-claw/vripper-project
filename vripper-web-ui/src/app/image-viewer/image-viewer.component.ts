import {
  ChangeDetectionStrategy,
  ChangeDetectorRef,
  Component,
  computed,
  DestroyRef,
  inject,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import {
  MAT_DIALOG_DATA,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';
import { Image } from '../domain/image.model';
import { ApplicationEndpointService } from '../services/application-endpoint.service';

import { statusIcon, statusLabel } from '../utils/utils';

export interface ImageViewerDialogData {
  postId: number;
  index: number;
}

type WheelMode = 'ZOOM' | 'BROWSE';

const WHEEL_MODE_KEY = 'vripper.viewer.wheelMode';

function readWheelMode(): WheelMode {
  try {
    const value = localStorage.getItem(WHEEL_MODE_KEY);
    if (value === 'ZOOM' || value === 'BROWSE') {
      return value;
    }
  } catch {
    // Ignore unavailable storage.
  }
  return 'ZOOM';
}

@Component({
  selector: 'app-image-viewer',
  imports: [MatButtonModule, MatDialogModule, MatIconModule, MatTooltipModule],
  templateUrl: './image-viewer.component.html',
  styleUrls: ['./image-viewer.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class ImageViewerComponent {
  private readonly endpoint = inject(ApplicationEndpointService);
  private readonly dialogRef = inject(MatDialogRef<ImageViewerComponent>);
  private readonly destroyRef = inject(DestroyRef);
  private readonly cdr = inject(ChangeDetectorRef);
  readonly data = inject<ImageViewerDialogData>(MAT_DIALOG_DATA);

  readonly images = signal<Image[]>([]);
  readonly orderedImages = computed(() =>
    [...this.images()].sort((a, b) => a.index - b.index)
  );
  readonly index = signal(this.data.index);
  readonly current = computed(
    () => this.orderedImages()[this.index()] ?? null
  );
  readonly imageSrc = computed(() => {
    const image = this.current();
    if (!image) {
      return '';
    }
    if (image.id > 0) {
      return `${this.endpoint.imageUrl(this.data.postId, image.id)}?v=${image.status}`;
    }
    return image.url || image.thumbUrl;
  });
  readonly zoom = signal(1);
  readonly offsetX = signal(0);
  readonly offsetY = signal(0);
  readonly zoomLabel = computed(() => `${Math.round(this.zoom() * 100) / 100}x`);
  readonly wheelMode = signal<WheelMode>(readWheelMode());
  readonly transform = computed(
    () =>
      `translate(${this.offsetX()}px, ${this.offsetY()}px) scale(${this.zoom()})`
  );

  readonly statusIcon = statusIcon;
  readonly statusLabel = statusLabel;
  private panStart: { x: number; y: number } | null = null;
  private wheelAccumulator = 0;

  constructor() {
    this.endpoint
      .postImages$(this.data.postId)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((batch) => this.mergeImages(batch));
  }

  private mergeImages(batch: Image[]) {
    if (batch.length === 0) {
      return;
    }
    this.images.update((current) => {
      const byKey = new Map(
        current.map((image) => [image.id > 0 ? image.id : image.url, image])
      );
      batch.forEach((image) =>
        byKey.set(image.id > 0 ? image.id : image.url, image)
      );
      return [...byKey.values()];
    });
    this.cdr.detectChanges();
  }

  close() {
    this.dialogRef.close();
  }

  previous() {
    if (this.index() > 0) {
      this.resetView();
      this.index.update((index) => index - 1);
    }
  }

  next() {
    if (this.index() < this.orderedImages().length - 1) {
      this.resetView();
      this.index.update((index) => index + 1);
    }
  }

  zoomIn() {
    this.zoom.update((zoom) => Math.min(6, zoom + 0.25));
  }

  zoomOut() {
    this.zoom.update((zoom) => Math.max(1, zoom - 0.25));
    if (this.zoom() === 1) {
      this.offsetX.set(0);
      this.offsetY.set(0);
    }
  }

  private resetView() {
    this.zoom.set(1);
    this.offsetX.set(0);
    this.offsetY.set(0);
  }

  onWheel(event: WheelEvent) {
    event.preventDefault();
    if (this.wheelMode() === 'ZOOM') {
      if (event.deltaY < 0) {
        this.zoomIn();
      } else {
        this.zoomOut();
      }
      return;
    }
    this.wheelAccumulator += event.deltaY;
    if (Math.abs(this.wheelAccumulator) < 60) {
      return;
    }
    if (this.wheelAccumulator > 0) {
      this.next();
    } else {
      this.previous();
    }
    this.wheelAccumulator = 0;
  }

  toggleWheelMode() {
    const mode: WheelMode = this.wheelMode() === 'ZOOM' ? 'BROWSE' : 'ZOOM';
    this.wheelMode.set(mode);
    this.wheelAccumulator = 0;
    try {
      localStorage.setItem(WHEEL_MODE_KEY, mode);
    } catch {
      // Ignore unavailable storage.
    }
  }

  startPan(event: PointerEvent) {
    if (
      this.zoom() <= 1 ||
      (event.target as HTMLElement | null)?.closest('button')
    ) {
      return;
    }
    this.panStart = {
      x: event.clientX - this.offsetX(),
      y: event.clientY - this.offsetY(),
    };
    (event.currentTarget as HTMLElement).setPointerCapture?.(event.pointerId);
  }

  pan(event: PointerEvent) {
    if (!this.panStart) {
      return;
    }
    this.offsetX.set(event.clientX - this.panStart.x);
    this.offsetY.set(event.clientY - this.panStart.y);
  }

  endPan() {
    this.panStart = null;
  }

  imageError(event: Event) {
    const image = event.target as HTMLImageElement;
    const fallback = this.current()?.thumbUrl;
    const source = this.imageSrc();
    if (!fallback || image.dataset['fallbackFor'] === source) {
      return;
    }
    image.dataset['fallbackFor'] = source;
    image.src = fallback;
  }
}
