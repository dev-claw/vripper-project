import { HttpInterceptorFn } from '@angular/common/http';
import { catchError, throwError } from 'rxjs';

export const authInterceptor: HttpInterceptorFn = (request, next) =>
  next(request).pipe(
    catchError((error: { status?: number }) => {
      if (error.status === 401 && request.url.includes('/api/')) {
        window.location.assign('/login');
      }
      return throwError(() => error);
    })
  );
