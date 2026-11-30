import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialogModule } from '@angular/material/dialog';
import { ApplicationEndpointService } from '../services/application-endpoint.service';
import { ServerInfo } from '../domain/server-info.model';
import { formatBytes } from '../utils/utils';

@Component({
  selector: 'app-about',
  imports: [MatDialogModule, MatButtonModule],
  templateUrl: './about.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class AboutComponent {
  private readonly endpoint = inject(ApplicationEndpointService);
  readonly info = signal<ServerInfo | null>(null);
  readonly formatBytes = formatBytes;

  constructor() {
    this.endpoint.serverInfo().subscribe((info) => this.info.set(info));
  }
}
