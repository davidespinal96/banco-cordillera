import { TestBed, fakeAsync, flushMicrotasks, tick } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import axe from 'axe-core';
import { AppComponent } from './app.component';

describe('Abrir CDT',()=>{
  let http:HttpTestingController;
  beforeEach(async()=>{await TestBed.configureTestingModule({imports:[AppComponent],providers:[provideHttpClient(),provideHttpClientTesting()]}).compileComponents();http=TestBed.inject(HttpTestingController);});
  afterEach(()=>http.verify());
  it('valida datos y solicita una cotización al servidor para mostrar sus condiciones',fakeAsync(()=>{
    const fixture=TestBed.createComponent(AppComponent);fixture.detectChanges();
    const component=fixture.componentInstance;
    expect(fixture.nativeElement.querySelector('label[for="monto"]')).toBeTruthy();expect(fixture.nativeElement.textContent).toContain('Sesión simulada activa: P-1001');
    component.form.patchValue({cuentaOrigen:"3201004417",monto:5_000_000,plazoDias:120,pagoAlVencimiento:"ABONO_CUENTA"});tick(500);
    const req=http.expectOne('/v1/cdts/cotizaciones');expect(req.request.method).toBe('POST');expect(req.request.headers.get('X-Cliente-Id')).toBe('P-1001');
    req.flush({id:'CDT-000148',estado:'COTIZADO',cuentaOrigen:'XXXXXX4417',monto:5_000_000,plazoDias:120,tasaEA:'9.20',fechaVencimiento:'2027-04-09',rendimientoBruto:146788,retencion:5871,valorNetoVencimiento:5140917});
    fixture.detectChanges();expect(fixture.nativeElement.textContent).toContain('9.20');expect(fixture.nativeElement.textContent).toContain('2027-04-09');
  }));
  it('no envía datos inválidos y comunica los errores de campo',fakeAsync(()=>{
    const fixture=TestBed.createComponent(AppComponent);fixture.detectChanges();const component=fixture.componentInstance;
    component.form.patchValue({monto:200,plazoDias:20});component.form.controls.monto.markAsTouched();component.form.controls.plazoDias.markAsTouched();fixture.detectChanges();tick(500);
    expect(component.form.invalid).toBeTrue();expect(fixture.nativeElement.textContent).toContain('monto entero');http.expectNone('/v1/cdts/cotizaciones');
  }));
  it('pasa el análisis automatizado axe WCAG 2.2 AA en el formulario inicial',async()=>{
    const fixture=TestBed.createComponent(AppComponent);fixture.detectChanges();
    const results=await axe.run(fixture.nativeElement,{runOnly:{type:'tag',values:['wcag2a','wcag2aa','wcag21a','wcag21aa','wcag22aa']}});
    expect(results.violations.map(v=>`${v.id}: ${v.help}`)).toEqual([]);
  });
  it('pasa axe en la pantalla de aceptación y certificado',async()=>{
    const fixture=TestBed.createComponent(AppComponent);const c=fixture.componentInstance;
    c.completed={id:'CDT-000148',estado:'ACTIVO',cuentaOrigen:'XXXXXX4417',monto:5000000,plazoDias:120,tasaEA:'9.20',fechaVencimiento:'2027-04-09',rendimientoBruto:146788,retencion:5871,valorNetoVencimiento:5140917,numeroCertificado:'CB-2026-0004812'};fixture.detectChanges();
    const results=await axe.run(fixture.nativeElement,{runOnly:{type:'tag',values:['wcag2a','wcag2aa','wcag21a','wcag21aa','wcag22aa']}});
    expect(results.violations.map(v=>`${v.id}: ${v.help}`)).toEqual([]);
  });  it('permite reintentar la cotización después de un error del servidor',fakeAsync(()=>{
    const fixture=TestBed.createComponent(AppComponent);fixture.detectChanges();const c=fixture.componentInstance;c.form.patchValue({cuentaOrigen:"3201004417",monto:5000000,plazoDias:120,pagoAlVencimiento:"ABONO_CUENTA"});tick(500);
    http.expectOne('/v1/cdts/cotizaciones').flush({mensaje:'temporal'}, {status:503,statusText:'Unavailable'});tick();
    c.form.controls.plazoDias.setValue(121);tick(500);const retry=http.expectOne('/v1/cdts/cotizaciones');retry.flush({id:'CDT-000149',estado:'COTIZADO',cuentaOrigen:'XXXXXX4417',monto:5000000,plazoDias:121,tasaEA:'9.20',fechaVencimiento:'2027-04-10',rendimientoBruto:148000,retencion:5920,valorNetoVencimiento:5142080});
    fixture.detectChanges();expect(fixture.nativeElement.textContent).toContain('9.20');
  }));  it('limpia los campos después de constituir y conserva el certificado',fakeAsync(()=>{
    const fixture=TestBed.createComponent(AppComponent);const c=fixture.componentInstance;c.quote={id:'CDT-000148',estado:'COTIZADO',cuentaOrigen:'XXXXXX4417',monto:5000000,plazoDias:120,tasaEA:'9.20',fechaVencimiento:'2027-04-09',rendimientoBruto:146788,retencion:5871,valorNetoVencimiento:5140917};
    const pending=c.accept();const req=http.expectOne('/v1/cdts/CDT-000148/constitucion');expect(req.request.headers.get('X-Cliente-Id')).toBe('P-1001');req.flush({...c.quote,estado:'ACTIVO',numeroCertificado:'CB-2026-0004812',constituidoEn:'2026-12-10T19:00:00Z'});flushMicrotasks();
    expect(c.form.controls.cuentaOrigen.value).toBe('');expect(c.form.controls.monto.value).toBeNull();expect(c.form.controls.plazoDias.value).toBeNull();expect(c.form.controls.pagoAlVencimiento.value).toBe('');expect(c.quote).toBeNull();expect(c.completed?.numeroCertificado).toBe('CB-2026-0004812');fixture.detectChanges();expect(fixture.nativeElement.textContent).toContain('CB-2026-0004812');
  }));});







