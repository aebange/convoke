import {ComponentFixture, TestBed} from '@angular/core/testing';
import {RouterTestingModule} from '@angular/router/testing';
import {PcSidenavComponent} from './pc-sidenav.component';
import {AuthService} from '../../../services/auth.service';

describe('PcSidenavComponent', () => {
  let fixture: ComponentFixture<PcSidenavComponent>;

  beforeEach(() => {
    TestBed.configureTestingModule({
      declarations: [PcSidenavComponent],
      imports: [RouterTestingModule],
      providers: [
        {
          provide: AuthService,
          useValue: {groupId: () => 42} as unknown as AuthService
        }
      ]
    });

    fixture = TestBed.createComponent(PcSidenavComponent);
    fixture.detectChanges();
  });

  it('links to the current group history', () => {
    const link = fixture.nativeElement.querySelector('[data-testid="desktop-history-link"]') as HTMLAnchorElement;

    expect(link).not.toBeNull();
    expect(link.getAttribute('href')).toBe('/page/42/history');
    expect(link.textContent).toContain('History');
  });

  it('links to the current group admin page', () => {
    const link = fixture.nativeElement.querySelector('[data-testid="desktop-admin-link"]') as HTMLAnchorElement;

    expect(link).not.toBeNull();
    expect(link.getAttribute('href')).toBe('/page/42/admin');
    expect(link.textContent).toContain('Admin');
  });
});
