import {
  ChangeDetectionStrategy,
  Component,
  computed,
  signal,
} from '@angular/core';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { MatListModule } from '@angular/material/list';
import { Post } from '../domain/post.model';

@Component({
  selector: 'app-post-contextmenu',
  imports: [MatCardModule, MatListModule, MatIconModule],
  templateUrl: './post-contextmenu.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class PostContextmenuComponent {
  post!: Post;

  readonly postSignal = signal<Post | null>(null);
  readonly canStart = computed(() => {
    const post = this.postSignal();
    if (!post) {
      return false;
    }
    return (
      post.status === 'STOPPED' ||
      post.status === 'ERROR' ||
      (post.status === 'FINISHED' && post.done !== post.total)
    );
  });
  readonly canStop = computed(() => {
    const status = this.postSignal()?.status;
    return status === 'DOWNLOADING' || status === 'PENDING';
  });
  readonly hasAction = computed(
    () => (this.postSignal()?.actionState ?? 'NONE') !== 'NONE'
  );

  set postValue(post: Post) {
    this.post = post;
    this.postSignal.set(post);
  }

  onPostStart!: () => void;
  onPostStop!: () => void;
  onPostRename!: () => void;
  onPostDelete!: () => void;
  onPostOpenLink!: () => void;
  onPostDetails!: () => void;
  onPostCustomFields!: () => void;
  onPostRunAction!: () => void;
  onPostRetryAction!: () => void;
  onPostSkipAction!: () => void;
  close!: () => void;
}
