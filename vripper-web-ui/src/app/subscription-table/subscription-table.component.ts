import { CommonModule } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  inject,
  signal,
} from '@angular/core';
import { MatDialog, MatDialogModule } from '@angular/material/dialog';
import { MatInputModule } from '@angular/material/input';
import { MatTableModule } from '@angular/material/table';
import { Thread } from '../domain/thread.model';
import { ApplicationEndpointService } from '../services/application-endpoint.service';
import {
  ThreadDialogData,
  ThreadSelectionComponent,
} from '../thread-selection/thread-selection.component';

@Component({
  selector: 'app-subscription-table',
  imports: [CommonModule, MatDialogModule, MatInputModule, MatTableModule],
  templateUrl: './subscription-table.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class SubscriptionTableComponent {
  private readonly endpoint = inject(ApplicationEndpointService);
  private readonly dialog = inject(MatDialog);

  readonly search = signal('');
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

  readonly filteredSubscriptions = computed(() => {
    const query = this.search().trim().toLowerCase();
    return this.endpoint.subscriptions().filter((subscription) => {
      if (!query) {
        return true;
      }
      return [
        subscription.title,
        subscription.link,
        String(subscription.threadId),
        subscription.forum,
        subscription.prefixId,
        subscription.starter,
        subscription.lastPoster,
      ].some((value) => value?.toLowerCase().includes(query));
    });
  });

  onSearch(value: string) {
    this.search.set(value);
  }

  onRowDoubleClicked(row: Thread) {
    const data: ThreadDialogData = { threadId: row.threadId };
    this.dialog.open(ThreadSelectionComponent, {
      data,
      maxWidth: '100vw',
      maxHeight: '100vh',
      width: '80vw',
      height: '80vh',
    });
  }
}
