import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import type { HoverPreviewItem } from './hover-preview.service';

@Component({
  selector: 'app-hover-preview',
  templateUrl: './hover-preview.component.html',
  styleUrls: ['./hover-preview.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class HoverPreviewComponent {
  readonly items = input.required<HoverPreviewItem[]>();

  fallback(event: Event, item: HoverPreviewItem) {
    const image = event.target as HTMLImageElement;
    if (!item.fallbackUrl || image.dataset['fallback'] === 'true') {
      return;
    }
    image.dataset['fallback'] = 'true';
    image.src = item.fallbackUrl;
  }
}
