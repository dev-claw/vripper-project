import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  OnDestroy,
  afterNextRender,
  inject,
  input,
  signal,
} from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { take } from 'rxjs';
import { PostPreviewService } from '../services/post-preview.service';

@Component({
  selector: 'app-post-cover',
  imports: [MatIconModule],
  template: `
    @if (url(); as url) {
      <img
        [src]="url"
        alt="Preview"
        loading="lazy"
        referrerpolicy="no-referrer"
        (error)="onError()" />
    } @else {
      <mat-icon>image</mat-icon>
    }
  `,
  styles: `
    :host {
      display: flex;
      align-items: center;
      justify-content: center;
      width: 100%;
      height: 100%;
      min-width: 48px;
      min-height: 48px;
      overflow: hidden;
    }

    img {
      width: 100%;
      height: 100%;
      object-fit: contain;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class PostCoverComponent implements OnDestroy {
  readonly postId = input.required<number>();
  readonly url = signal<string | null>(null);

  private readonly previews = inject(PostPreviewService);
  private readonly element = inject(ElementRef<HTMLElement>);
  private observer?: IntersectionObserver;

  constructor() {
    afterNextRender(() => this.observe());
  }

  ngOnDestroy() {
    this.observer?.disconnect();
  }

  onError() {
    this.url.set(null);
  }

  private observe() {
    if (!('IntersectionObserver' in window)) {
      this.load();
      return;
    }

    this.observer = new IntersectionObserver((entries) => {
      if (!entries.some((entry) => entry.isIntersecting)) {
        return;
      }
      this.observer?.disconnect();
      this.observer = undefined;
      this.load();
    });
    this.observer.observe(this.element.nativeElement);
  }

  private load() {
    this.previews
      .previews(this.postId())
      .pipe(take(1))
      .subscribe((urls) => {
        if (urls.length > 0) {
          this.url.set(urls[0]);
        }
      });
  }
}
