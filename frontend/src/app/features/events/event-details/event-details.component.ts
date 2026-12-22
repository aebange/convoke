import {Component} from '@angular/core';
import {HttpErrorResponse} from '@angular/common/http';
import {ActivatedRoute, ParamMap} from '@angular/router';
import {Observable, combineLatest, of, Subject, merge} from 'rxjs';
import {catchError, distinctUntilChanged, map, shareReplay, startWith, switchMap, take} from 'rxjs/operators';
import {AuthService} from '../../../services/auth.service';
import {AvailabilityService} from '../../../services/availability.service';
import {EventsService} from '../../../services/events.service';
import {MemberSessionService} from '../../../services/member-session.service';
import {AvailabilitySummary} from '../../../models/availability/availability.models';
import {
  EventDate,
  EventRsvp,
  EventStatus,
  EventSummary,
  ResolutionMethod,
  ResolutionMode,
  RsvpStatus
} from '../../../models/events/event.models';
import {
  findConfirmedDate,
  formatEventDateAndTime,
  formatVotingCutoff,
  formatVotingCutoffAbsolute
} from '../../../utilities/event-time';
import {browserTimeZone} from '../../../utilities/timezones';
import {candidateDateErrorMessage, maxDateValue, todayDateValue} from '../../../utilities/event-dates';

interface EventDetailsState {
  event: EventSummary | null;
  availability: AvailabilitySummary | null;
  loading: boolean;
  failed: boolean;
  notFound: boolean;
  viewerZone: string;
}

type EventLoadState = Omit<EventDetailsState, 'viewerZone'>;

interface RsvpOption {
  status: RsvpStatus;
  label: string;
  testId: string;
}

@Component({
  selector: 'app-event-details',
  templateUrl: './event-details.component.html',
  styleUrls: ['./event-details.component.scss']
})
export class EventDetailsComponent {

  public readonly state$: Observable<EventDetailsState>;
  public readonly canConfirm$: Observable<boolean>;
  public readonly groupId: number | null;
  public readonly rsvpOptions: RsvpOption[] = [
    {status: 'GOING', label: 'Going', testId: 'going'},
    {status: 'MAYBE', label: 'Maybe', testId: 'maybe'},
    {status: 'NOT_GOING', label: 'Not going', testId: 'not-going'}
  ];

  public newDate = '';
  public voteError: string | null = null;
  public addDateError: string | null = null;
  public confirmError: string | null = null;
  public rsvpGuestInput: string | null = null;
  public rsvpGuestError: string | null = null;
  public rsvpError: string | null = null;
  public rsvpEditing = false;
  public votingInFlight = false;
  public addDateInFlight = false;
  public confirmInFlight = false;
  public rsvpInFlight = false;
  public cancelDialogOpen = false;
  public cancelInFlight = false;
  public cancelError: string | null = null;

  private readonly activeMemberId: number | null;
  private readonly reloadRequests$ = new Subject<{showLoading: boolean}>();
  private rsvpGuestBadInput = false;

  public constructor(
    private route: ActivatedRoute,
    private eventsService: EventsService,
    private availabilityService: AvailabilityService,
    private authService: AuthService,
    private memberSessionService: MemberSessionService
  ) {
    const claims = this.authService.claims();
    this.groupId = claims && typeof claims.groupId === 'number' ? claims.groupId : null;
    this.activeMemberId = this.memberSessionService.currentMember()?.id ?? null;

    const viewerZone$ = this.memberSessionService.activeMember$.pipe(
      map(member => member?.timeZone ?? browserTimeZone()),
      distinctUntilChanged()
    );
    const eventState$ = this.route.paramMap.pipe(
      switchMap((params: ParamMap) => {
        const eventId = params.get('eventId');
        return combineLatest([
          merge(of({showLoading: true}), this.reloadRequests$),
          viewerZone$
        ]).pipe(
          switchMap(([request, viewerZone]: [{showLoading: boolean}, string]) =>
            this.requestEvent(eventId, request.showLoading, viewerZone))
        );
      }),
      shareReplay({bufferSize: 1, refCount: true})
    );
    this.state$ = combineLatest([
      eventState$,
      viewerZone$
    ]).pipe(
      map(([state, viewerZone]) => ({
        ...state,
        viewerZone
      }))
    );

    const activeMemberId$ = this.memberSessionService.activeMember$.pipe(
      map(member => member ? member.id : null)
    );
    this.canConfirm$ = combineLatest([this.state$, activeMemberId$]).pipe(
      map(([state, activeMemberId]) => this.isProposerCanConfirm(state.event, activeMemberId))
    );
  }

  private isProposerCanConfirm(event: EventSummary | null, activeMemberId: number | null): boolean {
    return event !== null
      && event.status === 'PROPOSED'
      && event.votingConfig !== null
      && event.votingConfig.resolutionMode === 'MANUAL'
      && activeMemberId !== null
      && activeMemberId === event.createdById;
  }

  public retry(): void {
    this.reloadRequests$.next({showLoading: true});
  }

  public statusLabel(status: EventStatus): string {
    if (status === 'CANCELLED') {
      return 'Cancelled';
    }
    return status === 'CONFIRMED' ? 'Confirmed' : 'Proposed';
  }

  public votingCutoffLabel(event: EventSummary, viewerZone: string): string {
    if (!event.votingConfig) {
      return '';
    }
    const cutoff = event.votingConfig.votingCutoff;
    const relative = formatVotingCutoff(
      cutoff,
      new Date(),
      event.status === 'CONFIRMED' ? event.confirmedAt : null);
    const absolute = formatVotingCutoffAbsolute(cutoff, viewerZone);
    return absolute ? `${relative} · ${absolute}` : relative;
  }

  public resolutionModeLabel(mode: ResolutionMode): string {
    return mode === 'MANUAL' ? 'Manual' : 'Automatic';
  }

  public resolutionMethodLabel(method: ResolutionMethod | null): string {
    switch (method) {
      case 'CONSENSUS':
        return 'Chosen at consensus';
      case 'CUTOFF':
        return 'Most votes';
      case 'NO_VOTES':
        return 'Default date';
      case 'NO_CONSENSUS':
        return 'No date had everyone\'s yes; default date used';
      case 'MANUAL':
        return 'Confirmed by the proposer';
      case 'SINGLE_DATE':
        return 'Only date';
      default:
        return '';
    }
  }

  public isLeadingDate(event: EventSummary, date: EventDate): boolean {
    return event.status === 'PROPOSED'
      && event.votingConfig !== null
      && event.votingConfig.resolutionMode === 'MANUAL'
      && event.leadingDateId === date.id;
  }

  public statusClass(status: EventStatus): string {
    if (status === 'CANCELLED') {
      return 'rounded-full bg-gray-100 px-3 py-1 text-xxs font-bold uppercase tracking-wider text-gray-600';
    }
    return status === 'CONFIRMED'
      ? 'rounded-full bg-secondary-50 px-3 py-1 text-xxs font-bold uppercase tracking-wider text-secondary-700'
      : 'rounded-full bg-primary-50 px-3 py-1 text-xxs font-bold uppercase tracking-wider text-primary';
  }

  public showDatesSection(event: EventSummary, viewerZone: string): boolean {
    if (event.status === 'CONFIRMED' || event.status === 'CANCELLED') {
      return this.scheduledDateLabel(event, viewerZone).length > 0;
    }
    return event.dates.length > 0;
  }

  public scheduledDateLabel(event: EventSummary, viewerZone: string): string {
    const date = findConfirmedDate(event);
    return date ? formatEventDateAndTime(event, date.date, viewerZone) : '';
  }

  public candidateDateLabel(event: EventSummary, date: EventDate, viewerZone: string): string {
    return formatEventDateAndTime(event, date.date, viewerZone);
  }

  public trackByDateId(_index: number, date: EventDate): number {
    return date.id;
  }

  public optionIdAt(event: EventSummary, index: number): number | null {
    const ids = event.votingConfig?.responseOptionIds;
    if (!ids || index < 0 || index >= ids.length) {
      return null;
    }
    return ids[index];
  }

  public votersForOption(date: EventDate, optionId: number | null): string[] {
    if (optionId === null) {
      return [];
    }
    return (date.votes ?? [])
      .filter(vote => vote.optionId === optionId)
      .map(vote => vote.memberName);
  }

  public isSelectedVote(date: EventDate, optionId: number | null): boolean {
    if (optionId === null || this.activeMemberId === null) {
      return false;
    }
    const vote = (date.votes ?? []).find(candidate => candidate.memberId === this.activeMemberId);
    return vote !== undefined && vote.optionId === optionId;
  }

  public isVotingOpen(event: EventSummary): boolean {
    if (!event.votingConfig) {
      return false;
    }
    const cutoff = new Date(event.votingConfig.votingCutoff).getTime();
    return !Number.isNaN(cutoff) && cutoff > Date.now();
  }

  public canVote(event: EventSummary): boolean {
    return event.status === 'PROPOSED'
      && event.votingConfig !== null
      && this.isVotingOpen(event);
  }

  public showVotingClosed(event: EventSummary): boolean {
    return event.status === 'PROPOSED'
      && event.votingConfig !== null
      && !this.isVotingOpen(event);
  }

  public showWaitingForProposer(event: EventSummary): boolean {
    return this.showVotingClosed(event)
      && event.votingConfig?.resolutionMode === 'MANUAL';
  }

  public canAddDate(event: EventSummary): boolean {
    return event.status === 'PROPOSED'
      && event.votingConfig !== null
      && event.votingConfig.membersCanAddDates
      && this.isVotingOpen(event);
  }

  public get minDate(): string {
    return todayDateValue();
  }

  public get maxDate(): string {
    return maxDateValue();
  }

  public onNewDateChange(event: Event): void {
    this.newDate = (event.target as HTMLInputElement).value;
    this.addDateError = null;
  }

  public currentRsvp(event: EventSummary): EventRsvp | null {
    if (this.activeMemberId === null) {
      return null;
    }
    return (event.rsvps ?? []).find(rsvp => rsvp.memberId === this.activeMemberId) ?? null;
  }

  public isRsvpSelected(event: EventSummary, status: RsvpStatus): boolean {
    return this.currentRsvp(event)?.status === status;
  }

  public rsvpsFor(event: EventSummary, status: RsvpStatus): EventRsvp[] {
    return (event.rsvps ?? []).filter(rsvp => rsvp.status === status);
  }

  public rsvpStatusLabel(status: RsvpStatus): string {
    switch (status) {
      case 'GOING':
        return 'Going';
      case 'MAYBE':
        return 'Maybe';
      default:
        return 'Not going';
    }
  }

  public showRsvpEditor(event: EventSummary): boolean {
    return this.rsvpEditing || this.currentRsvp(event) === null;
  }

  public showGuestInput(event: EventSummary): boolean {
    return this.showRsvpEditor(event);
  }

  public startEditRsvp(): void {
    this.rsvpEditing = true;
    this.rsvpGuestInput = null;
    this.rsvpGuestBadInput = false;
    this.rsvpGuestError = null;
    this.rsvpError = null;
  }

  public cancelEditRsvp(): void {
    this.rsvpEditing = false;
    this.rsvpGuestInput = null;
    this.rsvpGuestBadInput = false;
    this.rsvpGuestError = null;
    this.rsvpError = null;
  }

  public canSaveGuestCount(event: EventSummary): boolean {
    const status = this.currentRsvp(event)?.status;
    return this.rsvpEditing && (status === 'GOING' || status === 'MAYBE');
  }

  public saveGuestCount(event: EventSummary): void {
    const status = this.currentRsvp(event)?.status;
    if (status !== 'GOING' && status !== 'MAYBE') {
      return;
    }
    this.setRsvp(event, status);
  }

  public guestCountValue(event: EventSummary): string {
    if (this.rsvpGuestInput !== null) {
      return this.rsvpGuestInput;
    }
    return String(this.currentRsvp(event)?.guestCount ?? 0);
  }

  public onGuestCountChange(event: Event): void {
    const input = event.target as HTMLInputElement;
    this.rsvpGuestInput = input.value;
    this.rsvpGuestBadInput = input.validity?.badInput ?? false;
    this.rsvpGuestError = null;
  }

  public goingHeadcount(event: EventSummary): number {
    return (event.rsvps ?? [])
      .filter(rsvp => rsvp.status === 'GOING')
      .reduce((total, rsvp) => total + 1 + rsvp.guestCount, 0);
  }

  public setRsvp(event: EventSummary, status: RsvpStatus): void {
    if (this.rsvpInFlight) {
      return;
    }
    const groupName = this.authService.claims()?.groupName;
    if (!groupName) {
      return;
    }

    let guestCount = 0;
    if (status !== 'NOT_GOING') {
      const parsed = this.parseGuestCount(event);
      if (parsed === null) {
        this.rsvpGuestError = 'Guests must be a whole number between 0 and 10.';
        return;
      }
      guestCount = parsed;
    }
    this.rsvpGuestError = null;
    this.rsvpError = null;
    this.rsvpInFlight = true;
    this.eventsService.rsvp(groupName, event.id, {status, guestCount}).pipe(take(1)).subscribe({
      next: () => {
        this.rsvpInFlight = false;
        this.rsvpEditing = false;
        this.rsvpGuestInput = null;
        this.rsvpGuestBadInput = false;
        this.reloadRequests$.next({showLoading: false});
      },
      error: (error: HttpErrorResponse) => {
        this.rsvpInFlight = false;
        this.rsvpError = this.errorMessage(error, 'Could not save your RSVP. Please try again.');
      }
    });
  }

  private parseGuestCount(event: EventSummary): number | null {
    if (this.rsvpGuestBadInput) {
      return null;
    }
    const raw = this.guestCountValue(event).trim();
    if (raw.length === 0) {
      return 0;
    }
    if (!/^\d+$/.test(raw)) {
      return null;
    }
    const value = Number(raw);
    return Number.isInteger(value) && value >= 0 && value <= 10 ? value : null;
  }

  public castVote(event: EventSummary, date: EventDate, optionId: number | null): void {
    if (optionId === null || this.votingInFlight) {
      return;
    }
    const groupName = this.authService.claims()?.groupName;
    if (!groupName) {
      return;
    }

    this.voteError = null;
    this.votingInFlight = true;
    this.eventsService.vote(groupName, event.id, date.id, optionId).pipe(take(1)).subscribe({
      next: () => {
        this.votingInFlight = false;
        this.reloadRequests$.next({showLoading: false});
      },
      error: (error: HttpErrorResponse) => {
        this.votingInFlight = false;
        this.voteError = this.errorMessage(error, 'Could not save your vote. Please try again.');
      }
    });
  }

  public addDate(event: EventSummary): void {
    const date = this.newDate.trim();
    if (date.length === 0 || this.addDateInFlight) {
      return;
    }
    const validationError = candidateDateErrorMessage(date);
    if (validationError) {
      this.addDateError = validationError;
      return;
    }
    const groupName = this.authService.claims()?.groupName;
    if (!groupName) {
      return;
    }

    this.addDateError = null;
    this.addDateInFlight = true;
    this.eventsService.addDate(groupName, event.id, date).pipe(take(1)).subscribe({
      next: () => {
        this.addDateInFlight = false;
        this.newDate = '';
        this.reloadRequests$.next({showLoading: false});
      },
      error: (error: HttpErrorResponse) => {
        this.addDateInFlight = false;
        this.addDateError = this.errorMessage(error, 'Could not add that date. Please try again.');
      }
    });
  }

  public openCancelDialog(): void {
    if (this.cancelInFlight) {
      return;
    }
    this.cancelError = null;
    this.cancelDialogOpen = true;
  }

  public dismissCancelDialog(): void {
    if (this.cancelInFlight) {
      return;
    }
    this.cancelDialogOpen = false;
    this.cancelError = null;
  }

  public confirmCancel(event: EventSummary): void {
    if (this.cancelInFlight) {
      return;
    }
    const groupName = this.authService.claims()?.groupName;
    if (!groupName) {
      return;
    }

    this.cancelError = null;
    this.cancelInFlight = true;
    this.eventsService.cancel(groupName, event.id).pipe(take(1)).subscribe({
      next: () => {
        this.cancelInFlight = false;
        this.cancelDialogOpen = false;
        this.reloadRequests$.next({showLoading: false});
      },
      error: (error: HttpErrorResponse) => {
        this.cancelInFlight = false;
        this.cancelError = this.errorMessage(
          error,
          'Could not cancel this event. Please try again.',
          'You cannot cancel this event.');
      }
    });
  }

  public confirmDate(event: EventSummary, date: EventDate): void {
    if (this.confirmInFlight) {
      return;
    }
    const groupName = this.authService.claims()?.groupName;
    if (!groupName) {
      return;
    }

    this.confirmError = null;
    this.confirmInFlight = true;
    this.eventsService.confirm(groupName, event.id, date.id).pipe(take(1)).subscribe({
      next: () => {
        this.confirmInFlight = false;
        this.reloadRequests$.next({showLoading: false});
      },
      error: (error: HttpErrorResponse) => {
        this.confirmInFlight = false;
        this.confirmError = this.errorMessage(error, 'Could not confirm that date. Please try again.');
      }
    });
  }

  private errorMessage(error: HttpErrorResponse, fallback: string,
                       forbiddenMessage = 'You cannot add dates to this event.'): string {
    if (error.status < 500 && typeof error.error === 'string' && error.error.trim().length > 0) {
      return error.error.trim();
    }
    if (error.status === 403) {
      return forbiddenMessage;
    }
    if (error.status === 409) {
      return 'That action is not available right now.';
    }
    return fallback;
  }

  private requestEvent(rawEventId: string | null,
                       showLoading: boolean,
                       viewerZone: string): Observable<EventLoadState> {
    const groupName = this.authService.claims()?.groupName;
    const eventId = rawEventId !== null ? Number(rawEventId) : NaN;

    if (!Number.isInteger(eventId) || eventId <= 0) {
      return of({event: null, availability: null, loading: false, failed: false, notFound: true});
    }

    if (!groupName || this.groupId === null) {
      return of({event: null, availability: null, loading: false, failed: true, notFound: false});
    }

    const loaded$ = this.eventsService.get(groupName, eventId).pipe(
      switchMap((event: EventSummary) => this.loadAvailability(event, viewerZone).pipe(
        map((availability: AvailabilitySummary | null) => ({
          event,
          availability,
          loading: false,
          failed: false,
          notFound: false
        }))
      )),
      catchError((error: HttpErrorResponse) => of({
        event: null,
        availability: null,
        loading: false,
        failed: error.status !== 404,
        notFound: error.status === 404
      }))
    );

    return showLoading
      ? loaded$.pipe(startWith({event: null, availability: null, loading: true, failed: false, notFound: false}))
      : loaded$;
  }

  private loadAvailability(event: EventSummary, viewerZone: string): Observable<AvailabilitySummary | null> {
    const groupName = this.authService.claims()?.groupName;
    const dates = event.dates.map(date => date.date);
    if (!groupName || dates.length === 0) {
      return of(null);
    }
    const sorted = dates.slice().sort();
    return this.availabilityService.summary(
      groupName, sorted[0], sorted[sorted.length - 1], viewerZone)
      .pipe(catchError(() => of(null)));
  }
}
