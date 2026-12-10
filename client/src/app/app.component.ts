import { Component, inject } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { FormControl, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { catchError, debounceTime, distinctUntilChanged, firstValueFrom, of, switchMap } from 'rxjs';

type Quote = {
  id: string; estado: string; cuentaOrigen: string; monto: number; plazoDias: number;
  tasaEA: string; fechaVencimiento: string; rendimientoBruto: number; retencion: number;
  valorNetoVencimiento: number; pagoAlVencimiento?: string;
  numeroCertificado?: string; constituidoEn?: string;
};

@Component({selector:'app-root',standalone:true,imports:[ReactiveFormsModule],templateUrl:'./app.component.html'})
export class AppComponent {
  private http = inject(HttpClient);
  readonly session = { clienteId: 'P-1001' };
  form = new FormGroup({
    cuentaOrigen: new FormControl('', {nonNullable:true, validators:[Validators.required]}),
    monto: new FormControl<number|null>(null, [Validators.required, Validators.min(1_000_000), Validators.max(500_000_000), Validators.pattern(/^\d+$/)]),
    plazoDias: new FormControl<number|null>(null, [Validators.required, Validators.min(30), Validators.max(540), Validators.pattern(/^\d+$/)]),
    pagoAlVencimiento: new FormControl('ABONO_CUENTA', {nonNullable:true, validators:[Validators.required]})
  });
  quote: Quote|null = null;
  completed: Quote|null = null;
  error = '';
  busy = false;

  constructor() {
    this.form.valueChanges.pipe(
      debounceTime(450),
      distinctUntilChanged((a,b) => JSON.stringify(a) === JSON.stringify(b)),
      switchMap(v => {
        if (this.form.invalid || !v.monto || !v.plazoDias) {
          this.quote = null; this.error = ''; return of(null);
        }
        return this.http.post<Quote>('/v1/cdts/cotizaciones', v, {headers:{'X-Cliente-Id':this.session.clienteId}})
          .pipe(catchError(e => {this.error=this.message(e); return of(null);}));
      })
    ).subscribe(q => {this.quote=q; if(q)this.error='';});
  }

  getControl(name:'monto'|'plazoDias') { return this.form.controls[name]; }
  invalid(name:'monto'|'plazoDias') { const c=this.getControl(name); return c.touched && c.invalid; }
  money(n:number|undefined) { return n===undefined ? '—' : new Intl.NumberFormat('es-CO',{style:'currency',currency:'COP',maximumFractionDigits:0}).format(n); }

  async accept() {
    const pending=this.quote;
    if(!pending || this.busy) return;
    this.busy=true; this.error='';
    try {
      const result=await firstValueFrom(this.http.post<Quote>(`/v1/cdts/${pending.id}/constitucion`,null,{headers:{'X-Cliente-Id':this.session.clienteId}}));
      this.completed=result;
      this.quote=null;
      this.form.reset({cuentaOrigen:'',monto:null,plazoDias:null,pagoAlVencimiento:'ABONO_CUENTA'},{emitEvent:false});
      this.form.markAsPristine(); this.form.markAsUntouched();
    } catch(e) { this.error=this.message(e); }
    finally { this.busy=false; }
  }

  private message(e:unknown) {
    if(e instanceof HttpErrorResponse) {
      const code=e.error?.codigo;
      return code==='SALDO_INSUFICIENTE' ? 'La cuenta no tiene saldo suficiente.' :
        code==='COTIZACION_VENCIDA' ? 'La cotización venció. Vuelve a generar una cotización.' :
        e.error?.mensaje ?? 'No fue posible completar la solicitud.';
    }
    return 'Ocurrió un error. Intenta de nuevo.';
  }
}
