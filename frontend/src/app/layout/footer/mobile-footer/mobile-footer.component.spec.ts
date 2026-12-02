import {ComponentFixture, TestBed} from '@angular/core/testing';
import {RouterTestingModule} from '@angular/router/testing';
import {MobileFooterComponent} from './mobile-footer.component';

describe('MobileFooterComponent', () => {
  let fixture: ComponentFixture<MobileFooterComponent>;
  let component: MobileFooterComponent;

  beforeEach(() => {
    TestBed.configureTestingModule({
      declarations: [MobileFooterComponent],
      imports: [RouterTestingModule]
    });

    fixture = TestBed.createComponent(MobileFooterComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('includes a History navigation item', () => {
    expect(component.navItems.some(item => item.route === 'history')).toBeTrue();
    expect(fixture.nativeElement.textContent).toContain('History');
  });
});
