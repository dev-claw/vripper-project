import { BreakpointObserver, Breakpoints } from '@angular/cdk/layout';
import {
  ChangeDetectionStrategy,
  Component,
  inject,
  signal,
} from '@angular/core';
import { FormControl, FormGroup, ReactiveFormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import { MatOptionModule } from '@angular/material/core';
import {
  MAT_DIALOG_DATA,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { MatTabsModule } from '@angular/material/tabs';
import { MatTooltipModule } from '@angular/material/tooltip';
import {
  AutomationSettings,
  ConnectionSettings,
  DownloadSettings,
  ProxyType,
  Settings,
  SystemSettings,
  ViperSettings,
} from '../domain/settings.model';
import { ApplicationEndpointService } from '../services/application-endpoint.service';

@Component({
  selector: 'app-settings',
  imports: [
    MatButtonModule,
    MatDialogModule,
    MatCheckboxModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    MatOptionModule,
    MatSelectModule,
    MatTabsModule,
    MatTooltipModule,
    ReactiveFormsModule,
    MatSlideToggleModule,
  ],
  templateUrl: './settings.component.html',
  styleUrls: ['./settings.component.scss'],
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class SettingsComponent {
  private readonly endpoint = inject(ApplicationEndpointService);
  private readonly breakpointObserver = inject(BreakpointObserver);
  readonly data = inject<Settings>(MAT_DIALOG_DATA);
  readonly dialogRef = inject(MatDialogRef<SettingsComponent>);

  readonly mirrors = signal<string[]>([]);

  readonly viperGirlsSettingsForm = new FormGroup({
    login: new FormControl(false),
    username: new FormControl(''),
    password: new FormControl(''),
    thanks: new FormControl(false),
    host: new FormControl(''),
    requestLimit: new FormControl(2),
    fetchMetadata: new FormControl(false),
    watchSubscriptions: new FormControl(false),
    watchThreads: new FormControl(false),
    watchIntervalMinutes: new FormControl(15),
  });

  readonly downloadSettingsForm = new FormGroup({
    downloadPath: new FormControl(''),
    autoStart: new FormControl(false),
    autoQueueThreshold: new FormControl(0),
    forceOrder: new FormControl(false),
    forumSubDirectory: new FormControl(false),
    siteSubDirectory: new FormControl(false),
    threadSubLocation: new FormControl(false),
    clearCompleted: new FormControl(false),
    appendPostId: new FormControl(false),
    lowercaseExtensions: new FormControl(false),
  });

  readonly connectionSettingsForm = new FormGroup({
    maxConcurrentPerHost: new FormControl(0),
    maxGlobalConcurrent: new FormControl(0),
    timeout: new FormControl(0),
    maxAttempts: new FormControl(0),
    proxyType: new FormControl('NONE'),
    proxyHost: new FormControl(''),
    proxyPort: new FormControl(1080),
  });

  readonly systemSettingsForm = new FormGroup({
    tempPath: new FormControl(''),
    maxEventLog: new FormControl(0),
    enableClipboardMonitoring: new FormControl(false),
    clipboardPollingRate: new FormControl(500),
    logLevel: new FormControl('INFO'),
  });

  readonly automationSettingsForm = new FormGroup({
    enabled: new FormControl(false),
    mode: new FormControl('REVIEW'),
    compress: new FormControl(false),
    action: new FormControl('NONE'),
    moveDestination: new FormControl(''),
    moveOverride: new FormControl(false),
    webhookUrl: new FormControl(''),
    webhookMethod: new FormControl('POST'),
    webhookPayload: new FormControl(''),
    scriptPath: new FormControl(''),
    scriptArguments: new FormControl(''),
    requiredCustomFields: new FormControl(''),
  });

  readonly hostSettingsForm = new FormGroup({
    tryToFetchOriginalFilename: new FormControl(false),
  });

  constructor() {
    this.viperGirlsSettingsForm.reset(this.data.viperSettings);
    this.downloadSettingsForm.reset(this.data.downloadSettings);
    this.connectionSettingsForm.reset(this.data.connectionSettings);
    this.systemSettingsForm.reset(this.data.systemSettings);
    this.automationSettingsForm.reset({
      ...(this.data.automationSettings ?? ({} as AutomationSettings)),
      requiredCustomFields: (
        this.data.automationSettings?.requiredCustomFields ?? []
      ).join(', '),
    });
    this.hostSettingsForm.reset({
      tryToFetchOriginalFilename:
        this.data.hostSettings?.['IMX']?.[
          'TRY_TO_FETCH_ORIGINAL_FILENAME'
        ] === 'true',
    });

    this.endpoint
      .proxies()
      .subscribe((mirrors) => this.mirrors.set(mirrors ?? []));

    this.breakpointObserver
      .observe(Breakpoints.HandsetPortrait)
      .subscribe((result) => {
        if (result.matches) {
          this.dialogRef.updateSize('100vw', '80vh');
        } else {
          this.dialogRef.updateSize('80vw', '80vh');
        }
      });
  }

  onProxyTypeChange = (proxyType: ProxyType) => {
    const port = this.connectionSettingsForm.controls.proxyPort.value;
    if (proxyType === 'HTTP' && (port === 1080 || port === 443)) {
      this.connectionSettingsForm.controls.proxyPort.setValue(8080);
    } else if (proxyType === 'SOCKS5' && (port === 8080 || port === 443)) {
      this.connectionSettingsForm.controls.proxyPort.setValue(1080);
    } else if (proxyType === 'HTTPS' && (port === 1080 || port === 8080)) {
      this.connectionSettingsForm.controls.proxyPort.setValue(443);
    }
  };

  save = () => {
    const automation = this.automationSettingsForm.value as Omit<
      AutomationSettings,
      'requiredCustomFields'
    > & { requiredCustomFields: string };
    this.endpoint
      .newSettings({
        viperSettings: {
          ...(this.viperGirlsSettingsForm.value as ViperSettings),
        },
        connectionSettings: {
          ...(this.connectionSettingsForm.value as ConnectionSettings),
        },
        downloadSettings: {
          ...(this.downloadSettingsForm.value as DownloadSettings),
        },
        systemSettings: {
          ...(this.systemSettingsForm.value as SystemSettings),
        },
        automationSettings: {
          ...automation,
          requiredCustomFields: automation.requiredCustomFields
            .split(',')
            .map((value) => value.trim())
            .filter((value) => value.length > 0),
        },
        hostSettings: {
          ...this.data.hostSettings,
          IMX: {
            ...this.data.hostSettings?.['IMX'],
            TRY_TO_FETCH_ORIGINAL_FILENAME: String(
              this.hostSettingsForm.value.tryToFetchOriginalFilename
            ),
          },
        },
      } as Settings)
      .subscribe((settings) => {
        this.endpoint.settings.set(settings);
        this.dialogRef.close();
      });
  };
}
