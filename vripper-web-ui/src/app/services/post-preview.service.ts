import { Injectable, inject } from '@angular/core';
import {
  Observable,
  catchError,
  map,
  of,
  shareReplay,
  tap,
} from 'rxjs';
import { ApplicationEndpointService } from './application-endpoint.service';

@Injectable({
  providedIn: 'root',
})
export class PostPreviewService {
  private readonly endpoint = inject(ApplicationEndpointService);
  private readonly cache = new Map<number, string[]>();
  private readonly pending = new Map<number, Observable<string[]>>();

  previews(postId: number): Observable<string[]> {
    const cached = this.cache.get(postId);
    if (cached) {
      return of(cached);
    }

    const pending = this.pending.get(postId);
    if (pending) {
      return pending;
    }

    const request = this.endpoint.postPreviews$(postId).pipe(
      map((urls) => urls.filter((url) => url.trim().length > 0)),
      tap((urls) => {
        this.pending.delete(postId);
        if (urls.length > 0) {
          this.cache.set(postId, urls);
        }
      }),
      catchError(() => {
        this.pending.delete(postId);
        return of([]);
      }),
      shareReplay(1)
    );

    this.pending.set(postId, request);
    return request;
  }
}
