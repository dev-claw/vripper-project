import { ChangeDetectionStrategy, Component } from '@angular/core';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { MatListModule } from '@angular/material/list';
import { Thread } from '../domain/thread.model';

@Component({
  selector: 'app-thread-contextmenu',
  imports: [MatCardModule, MatListModule, MatIconModule],
  templateUrl: './thread-contextmenu.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class ThreadContextmenuComponent {
  thread!: Thread;

  onThreadSelection!: () => void;
  onThreadOpenLink!: () => void;
  onThreadDelete!: () => void;
  close!: () => void;
}
