import { BreakpointObserver, Breakpoints } from '@angular/cdk/layout';
import { CommonModule } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  inject,
  signal,
} from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import {
  MAT_DIALOG_DATA,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatTableModule } from '@angular/material/table';
import { MatTooltipModule } from '@angular/material/tooltip';
import { map, scan } from 'rxjs/operators';
import { Image } from '../domain/image.model';
import { HoverPreviewService } from '../hover-preview/hover-preview.service';
import { ApplicationEndpointService } from '../services/application-endpoint.service';
import {
  progress,
  statusIcon,
  statusLabel,
} from '../utils/utils';

export interface ImageDialogData {
  postId: number;
}

@Component({
  selector: 'app-images',
  imports: [
    CommonModule,
    MatDialogModule,
    MatButtonModule,
    MatIconModule,
    MatProgressBarModule,
    MatTableModule,
    MatTooltipModule,
  ],
  templateUrl: './images.component.html',
  styleUrls: ['./images.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class ImagesComponent {
  private readonly endpoint = inject(ApplicationEndpointService);
  private readonly hoverPreview = inject(HoverPreviewService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly breakpointObserver = inject(BreakpointObserver);
  readonly data = inject<ImageDialogData>(MAT_DIALOG_DATA);
  readonly dialogRef = inject(MatDialogRef<ImagesComponent>);

  readonly displayedColumns = ['thumb', 'index', 'url', 'progress', 'status'];
  readonly columnsToDisplay = toSignal(
    this.breakpointObserver
      .observe([Breakpoints.XSmall, Breakpoints.Small, Breakpoints.Medium])
      .pipe(
        map((result) =>
          result.matches
            ? ['thumb', 'index', 'progress', 'status']
            : ['thumb', 'index', 'url', 'progress', 'status']
        )
      ),
    { initialValue: ['thumb', 'index', 'url', 'progress', 'status'] }
  );

  readonly images = toSignal(
    this.endpoint.postImages$(this.data.postId).pipe(
      scan((acc: Image[], batch: Image[]) => {
        const byKey = new Map(
          acc.map((image) => [image.id > 0 ? image.id : image.url, image])
        );
        batch.forEach((image) =>
          byKey.set(image.id > 0 ? image.id : image.url, image)
        );
        return [...byKey.values()];
      }, [] as Image[])
    ),
    { initialValue: [] as Image[] }
  );

  readonly orderedImages = computed(() =>
    [...this.images()].sort((a, b) => a.index - b.index)
  );

  showImagePreview(image: Image, event: MouseEvent) {
    this.hoverPreview.show(event.currentTarget as HTMLElement, [
      {
        url: image.url || image.thumbUrl,
        fallbackUrl: image.thumbUrl,
      },
    ]);
  }

  hideImagePreview() {
    this.hoverPreview.hide();
  }

  readonly progress = progress;
  readonly statusIcon = statusIcon;
  readonly statusLabel = statusLabel;

  constructor() {
    this.destroyRef.onDestroy(() => this.hoverPreview.hide());
    this.breakpointObserver
      .observe([Breakpoints.XSmall, Breakpoints.Small, Breakpoints.Medium])
      .subscribe((result) => {
        if (result.matches) {
          this.dialogRef.updateSize('100vw', '80vh');
        } else {
          this.dialogRef.updateSize('80vw', '80vh');
        }
        this.dialogRef.updatePosition();
      });
  }
}
