import {
  ChangeDetectionStrategy,
  Component,
  inject,
  signal,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCheckboxModule } from '@angular/material/checkbox';
import {
  MAT_DIALOG_DATA,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import { FormsModule } from '@angular/forms';

export interface ConfirmDialogData {
  message: string;
  confirmCallback: (option: boolean) => void;
  optionLabel?: string;
}

@Component({
  selector: 'app-confirm',
  imports: [MatDialogModule, MatButtonModule, MatCheckboxModule, FormsModule],
  templateUrl: './confirm.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class ConfirmComponent {
  readonly data = inject<ConfirmDialogData>(MAT_DIALOG_DATA);
  private readonly dialogRef = inject(MatDialogRef<ConfirmComponent>);

  readonly option = signal(false);

  confirm() {
    this.data.confirmCallback(this.option());
    this.dialogRef.close();
  }
}
