import {
  Overlay,
  OverlayPositionBuilder,
  OverlayRef,
} from '@angular/cdk/overlay';
import { ComponentPortal } from '@angular/cdk/portal';
import { Injectable, inject } from '@angular/core';
import { HoverPreviewComponent } from './hover-preview.component';

export interface HoverPreviewItem {
  url: string;
  fallbackUrl?: string;
}

@Injectable({ providedIn: 'root' })
export class HoverPreviewService {
  private readonly overlay = inject(Overlay);
  private readonly positionBuilder = inject(OverlayPositionBuilder);
  private overlayRef: OverlayRef | null = null;

  show(anchor: HTMLElement, items: HoverPreviewItem[]) {
    this.hide();
    if (items.length === 0) {
      return;
    }
    const positionStrategy = this.positionBuilder
      .flexibleConnectedTo(anchor)
      .withPositions([
        {
          originX: 'end',
          originY: 'top',
          overlayX: 'start',
          overlayY: 'top',
          offsetX: 8,
        },
        {
          originX: 'start',
          originY: 'top',
          overlayX: 'end',
          overlayY: 'top',
          offsetX: -8,
        },
        {
          originX: 'start',
          originY: 'top',
          overlayX: 'start',
          overlayY: 'bottom',
          offsetY: -8,
        },
        {
          originX: 'start',
          originY: 'bottom',
          overlayX: 'start',
          overlayY: 'top',
          offsetY: 8,
        },
      ])
      .withPush(true)
      .withViewportMargin(8);
    const overlayRef = this.overlay.create({
      positionStrategy,
      panelClass: 'hover-preview-pane',
    });
    const componentRef = overlayRef.attach(
      new ComponentPortal(HoverPreviewComponent)
    );
    componentRef.setInput('items', items);
    overlayRef.updatePosition();
    this.overlayRef = overlayRef;
  }

  hide() {
    this.overlayRef?.dispose();
    this.overlayRef = null;
  }
}
