import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import {
  FormArray,
  FormControl,
  FormGroup,
  ReactiveFormsModule,
} from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import {
  MAT_DIALOG_DATA,
  MatDialogModule,
  MatDialogRef,
} from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { CustomField, Post } from '../domain/post.model';
import { ApplicationEndpointService } from '../services/application-endpoint.service';

export interface CustomFieldsDialogData {
  post: Post;
}

@Component({
  selector: 'app-custom-fields',
  imports: [
    MatButtonModule,
    MatDialogModule,
    MatFormFieldModule,
    MatIconModule,
    MatInputModule,
    ReactiveFormsModule,
  ],
  templateUrl: './custom-fields.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: true,
})
export class CustomFieldsComponent {
  private readonly endpoint = inject(ApplicationEndpointService);
  private readonly dialogRef = inject(MatDialogRef<CustomFieldsComponent>);
  readonly data = inject<CustomFieldsDialogData>(MAT_DIALOG_DATA);

  readonly fields = new FormArray<FormGroup<{ name: FormControl<string>; value: FormControl<string> }>>(
    (this.data.post.customFields ?? []).map(
      (field) =>
        new FormGroup({
          name: new FormControl(field.name, { nonNullable: true }),
          value: new FormControl(field.value, { nonNullable: true }),
        })
    )
  );

  add() {
    this.fields.push(
      new FormGroup({
        name: new FormControl('', { nonNullable: true }),
        value: new FormControl('', { nonNullable: true }),
      })
    );
  }

  remove(index: number) {
    this.fields.removeAt(index);
  }

  save() {
    const customFields: CustomField[] = this.fields.getRawValue()
      .filter((field) => field.name.trim())
      .map((field) => ({
        name: field.name.trim(),
        value: field.value ?? '',
      }));
    this.endpoint
      .updateCustomFields(this.data.post.id, customFields)
      .subscribe(() => this.dialogRef.close());
  }
}
