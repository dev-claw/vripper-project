import { provideZonelessChangeDetection } from '@angular/core';
import { bootstrapApplication } from '@angular/platform-browser';

import { AppComponent } from './app/app.component';
import { BASE_URL, WS_BASE_URL } from './app/base-url.token';
import {
  provideHttpClient,
  withInterceptors,
  withXhr,
} from '@angular/common/http';
import { provideAnimations } from '@angular/platform-browser/animations';
import { authInterceptor } from './app/services/auth.interceptor';

bootstrapApplication(AppComponent, {
  providers: [
    provideZonelessChangeDetection(),
    provideHttpClient(withXhr(), withInterceptors([authInterceptor])),
    provideAnimations(),
    {
      provide: BASE_URL,
      useFactory: () => '',
    },
    {
      provide: WS_BASE_URL,
      useFactory: () => {
        const loc = window.location;
        let newUri;
        if (loc.protocol === 'https:') {
          newUri = 'wss:';
        } else {
          newUri = 'ws:';
        }
        newUri += `//${loc.host}`;
        return newUri;
      },
    },
  ],
});
