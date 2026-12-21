<template>
  <PwaPage :stale="stale">
    <div v-if="trip" class="today__pages">
      <!-- начальник поезда листает свои рейсы свайпом или плавающими кружками по краям -->
      <div class="today__turns" :style="turnsStyle">
        <q-btn
          v-if="pageIndex > 0"
          round
          dense
          unelevated
          outline
          color="primary"
          icon="chevron_left"
          class="today__turn today__turn--prev zs-soft-border"
          :title="t('Предыдущий лист')"
          @click="turnPage(-1)"
        />
        <q-btn
          v-if="pageIndex >= 0 && pageIndex < pages.length - 1"
          round
          dense
          unelevated
          outline
          color="primary"
          icon="chevron_right"
          class="today__turn today__turn--next zs-soft-border"
          :title="t('Следующий лист')"
          @click="turnPage(1)"
        />
      </div>
      <q-tab-panels
        v-if="trip"
        :model-value="trip.id"
        animated
        :swipeable="pages.length > 1"
        class="today__sheets"
        @update:model-value="openPage"
      >
        <!-- содержимое есть только у открытого листа -->
        <q-tab-panel v-for="page in pages" :key="page.id" :name="page.id" class="today__sheet q-pa-none">
          <!-- рейс листа; не у начальника поезда — текущий рейс пользователя или соседний (по ссылке) -->
          <div v-if="trip" class="today__trip q-pa-md">
            <!-- заголовок, статус -->
            <div class="today__trip-head">
              <div class="today__trip-name">
                {{ trip.routeNumbers }} • {{ trip.name }}
                <!-- по высоте названия кружки листания стоят между ним и плашкой состояния -->
                <q-resize-observer @resize="(size: { height: number }) => (nameHeight = size.height)" />
              </div>
              <div class="today__trip-badges"><DictBadge :id="trip.tripStatusType" dict="TripState" /></div>
            </div>
            <!-- ЛНП рейса в плане: «Отметить готовность рейса» — над отправлением; пока готовность не отмечена,
                 отправление не отмечается; отмена отметки — ссылкой -->
            <template v-if="readyShown">
              <q-btn
                v-if="!lnpReady"
                unelevated
                no-caps
                color="primary"
                class="zs-pwa-btn"
                :disable="markRunning"
                :label="t('Отметить готовность рейса')"
                @click="readyAsk = true"
              />
              <SoftLink
                v-else
                text="Отменить готовность рейса"
                class="today__switch today__ready-undo"
                @click="readyAsk = false"
              />
            </template>
            <div class="today__tiles">
              <div v-if="trip.crewDutyType === CrewDuty.CONDUCTOR && trip.wagons.length > 0" class="today__tile">
                <span class="today__tile-key">{{ t('Мой вагон') }}</span>
                <span class="today__tile-value zs-mono">{{ trip.wagons.join(', ') }}</span>
              </div>
              <div
                v-else
                role="button"
                tabindex="0"
                class="today__tile today__tile--time q-py-sm q-px-md"
                :class="{ 'today__tile--action': canDepart || fixDeparture }"
                :style="trip.departedDt ? markedStyle : undefined"
                @click="canDepart ? openMark(true) : fixDeparture && openFix(true)"
              >
                <span class="today__tile-key">{{
                  trip.departedDt ? t('Отправление') : t('Плановое отправление')
                }}</span>
                <span class="today__tile-value">{{ formatDateTime(trip.departedDt ?? trip.plannedDt) }}</span>
                <span v-if="trip.departedDt" class="today__tile-delay">{{
                  delayText(trip.plannedDt, trip.departedDt)
                }}</span>
              </div>
              <div
                role="button"
                tabindex="0"
                class="today__tile today__tile--time q-py-sm q-px-md"
                :class="{ 'today__tile--action': canArrive || fixArrival }"
                :style="trip.arrivedDt ? markedStyle : undefined"
                @click="canArrive ? openMark(false) : fixArrival && openFix(false)"
              >
                <span class="today__tile-key">{{ trip.arrivedDt ? t('Прибытие') : t('Плановое прибытие') }}</span>
                <span class="today__tile-value">{{ formatDateTime(trip.arrivedDt ?? trip.arrival) }}</span>
                <span v-if="trip.arrivedDt" class="today__tile-delay">{{
                  delayText(trip.arrival, trip.arrivedDt)
                }}</span>
              </div>
            </div>
            <!-- ошибка отметки отправления или прибытия — здесь, в карточке рейса, а не в окне даты -->
            <ErrorBox
              v-if="markError"
              :error="markError"
              closable
              class="today__error q-py-sm q-px-md"
              @close="markError = null"
            />
            <!-- плановые прицепки и отцепки рейса — под плитками, над ними разделитель; «Отцепка» / «Прицепка» — ниже, под
                   своим разделителем. Слева операция, справа кнопки; ожидающие, подтверждённые и отменённые (с кнопкой «Вернуть
                   план») — все строками; без прав и связи кнопок нет -->
            <div v-if="planRows.length > 0" class="today__plans q-pt-md">
              <div v-for="c in planRows" :key="changeKey(c)" class="today__plan q-py-xs">
                <!-- три строки: операция и вагон; станция и время по плану; состояние — «не подтверждён», «просрочен»,
                       «выполнено 21.12 23:00», «отменено» -->
                <div class="today__plan-text">
                  <span class="today__plan-what"><ChangeTitle :change="c" /></span>
                  <span class="today__plan-where">{{ planWhere(c) }}</span>
                  <span v-if="statusText(c)" :class="statusClass(c)">{{ statusText(c) }}</span>
                </div>
                <div v-if="planButtons(c) && isOnline" class="today__plan-btns">
                  <!-- подтверждённый и выполненный: «Отменить» — удалить факт (план снова ожидает); после факта вагон ещё
                         прицепляли или отцепляли — серая, нажатие объясняет, что сначала отменить -->
                  <q-btn
                    v-if="isFactRow(c) || isDone(c)"
                    unelevated
                    outline
                    no-caps
                    :color="undoLast(c) ? 'primary' : 'grey-6'"
                    class="zs-pwa-btn zs-soft-border"
                    :disable="markRunning"
                    :label="t('Отменить')"
                    @click="undoing = c"
                  />
                  <q-btn
                    v-else-if="isCancelled(c)"
                    unelevated
                    outline
                    no-caps
                    color="primary"
                    class="zs-pwa-btn zs-soft-border"
                    :disable="markRunning"
                    :label="t('Вернуть план')"
                    @click="restorePlan(c)"
                  />
                  <template v-else>
                    <q-btn
                      v-if="c.canMark"
                      unelevated
                      no-caps
                      color="primary"
                      class="zs-pwa-btn"
                      :label="t('Подтвердить')"
                      @click="router.push({ name: 'pwa-trip-mark', params: { id: trip.tripRoute, change: c.id } })"
                    />
                    <q-btn
                      unelevated
                      outline
                      no-caps
                      color="primary"
                      class="zs-pwa-btn zs-soft-border"
                      :disable="markRunning"
                      :label="t('Отменить план')"
                      @click="cancelling = c"
                    />
                  </template>
                </div>
              </div>
            </div>
            <div v-if="canArrive" class="today__coupling q-pt-md">
              <router-link :to="couplingLink(trip.tripRoute, 'detach')" class="today__coupling-link q-px-md">{{
                t('Отцепка')
              }}</router-link>
              <router-link :to="couplingLink(trip.tripRoute, 'attach')" class="today__coupling-link q-px-md">{{
                t('Прицепка')
              }}</router-link>
            </div>
            <!-- отметку можно отменить, пока её можно исправить: 10 минут после неё -->
            <q-btn
              v-if="fixDeparture || fixArrival"
              unelevated
              outline
              no-caps
              color="error"
              class="zs-pwa-btn bg-white q-px-md"
              :disable="markRunning"
              :label="fixDeparture ? t('Отменить отметку об отправлении') : t('Отменить отметку о прибытии')"
              @click="cancelMark(fixDeparture)"
            />
            <SoftLink
              v-if="switchTo"
              :text="switchText"
              class="today__switch"
              @click="showOtherTrip = !showOtherTrip"
            />
          </div>

          <!-- начальник поезда распределяет проводников по вагонам; оформление — как у разделов заявок -->
          <section v-if="trip?.crewDutyType === CrewDuty.LNP" class="today__crew">
            <div class="today__crew-card q-pa-md">
              <div v-if="norm" class="today__crew-attrs">
                <!-- «Вагоны: 7 Состав [без ответственных 4] [Проводники не по норме]» — плашки в конце: вагоны поезда рейса,
                     за которые никто из бригады не отвечает, и не выполнена комплектация вагонов (нарушения
                     проводников — у строки «Проводники»). «Состав» — экран «Ответственные» в режиме «Вагоны»; без права менять или у отменённого рейса — просмотр состава -->
                <span class="today__crew-top">{{ t('Вагоны') }}</span>
                <span
                  >{{ norm.wagons.length
                  }}<SoftLink
                    text="Состав"
                    class="q-ml-sm"
                    @click="
                      router.push(
                        isChief && trip.tripStatusType !== TripStatus.CANCELLED
                          ? { name: 'pwa-trip-responsibles', params: { id: trip.tripRoute } }
                          : { name: 'pwa-trip-wagons', params: { id: trip.tripRoute } },
                      )
                    "
                  /><ReadinessChip
                    v-if="noResponsible > 0"
                    :level="ReadinessLevel.PROBLEM"
                    class="q-ml-sm text-no-wrap"
                    >{{ t('без ответственных {n}', { n: noResponsible }) }}</ReadinessChip
                  ><ReadinessChip
                    v-if="norm.wagons.some((w) => w.wagonIssues.length > 0)"
                    :level="normLevel"
                    class="q-ml-sm text-no-wrap"
                    >{{ t('Проводники не по норме') }}</ReadinessChip
                  ></span
                >
                <span>{{ t('ЛНП') }}</span>
                <!-- «Изменить» — заменить или снять ЛНП и ПЭМ: страница «Начальник поезда и ПЭМ» -->
                <span
                  ><UserName v-if="member(CrewDuty.LNP)" :user="member(CrewDuty.LNP)!.usr" /><template v-else>{{
                    t('не назначен')
                  }}</template
                  ><SoftLink
                    v-if="isChief && trip.tripStatusType !== TripStatus.CANCELLED"
                    text="Изменить"
                    class="q-ml-sm"
                    @click="
                      router.push({
                        name: 'pwa-trip-crew-duties',
                        params: { id: trip.id },
                        query: { duty: CrewDuty.LNP },
                      })
                    "
                /></span>
                <span>{{ t('ПЭМ') }}</span>
                <span
                  ><UserName v-if="member(CrewDuty.PEM)" :user="member(CrewDuty.PEM)!.usr" /><template v-else>{{
                    t('не назначен')
                  }}</template
                  ><SoftLink
                    v-if="isChief && trip.tripStatusType !== TripStatus.CANCELLED"
                    text="Изменить"
                    class="q-ml-sm"
                    @click="
                      router.push({
                        name: 'pwa-trip-crew-duties',
                        params: { id: trip.id },
                        query: { duty: CrewDuty.PEM },
                      })
                    "
                /></span>
                <!-- «Проводники: 10 Ответственные [Проводники не по норме] [не назначено 2 проводника]» — плашки:
                     у проводников вагоны не по правилу (несоседние, больше двух) и проводники рейса без вагона;
                     строкой ниже ПЭМ; подпись — по верху значения: значение переносится на вторую строку -->
                <span class="today__crew-top">{{ t('Проводники') }}</span>
                <span
                  >{{
                    conductorCount
                  }}<!-- ЛНП меняет ответственных за вагоны поезда (Ф-РЕЙ-08) — на своём экране; у прибывшего рейса
                         экран правит текущих ответственных после рейса; открывается в режиме «Бригада» --><SoftLink
                    v-if="isChief && trip.tripStatusType !== TripStatus.CANCELLED"
                    text="Ответственные"
                    class="q-ml-sm"
                    @click="
                      router.push({
                        name: 'pwa-trip-responsibles',
                        params: { id: trip.tripRoute },
                        query: { mode: 'crew' },
                      })
                    "
                  /><ReadinessChip
                    v-if="norm.badConductors.length > 0"
                    :level="normLevel"
                    class="q-ml-sm text-no-wrap"
                    >{{ t('Проводники не по норме') }}</ReadinessChip
                  ><ReadinessChip
                    v-if="norm.pool.length > 0"
                    :level="ReadinessLevel.PROBLEM"
                    class="q-ml-sm text-no-wrap"
                    >{{ t('не назначено {n} проводников', norm.pool.length) }}</ReadinessChip
                  ></span
                >
              </div>
              <!-- план ответственных после рейса, пока рейс не прибыл — кнопкой в карточке бригады -->
              <div
                v-if="
                  isChief &&
                  (trip.tripStatusType === TripStatus.PLANNED || trip.tripStatusType === TripStatus.IN_PROGRESS)
                "
                class="today__coupling q-pt-md"
              >
                <router-link
                  :to="{ name: 'pwa-trip-responsibles', params: { id: trip.tripRoute }, query: { after: '1' } }"
                  class="today__coupling-link q-px-md"
                  >{{ t('Ответственные после рейса') }}</router-link
                >
              </div>
            </div>
          </section>
        </q-tab-panel>
      </q-tab-panels>
    </div>

    <!-- мастер депо: рейсы в пути через станцию депо -->
    <div v-for="tr in depotRoutes" :key="tr.id" class="today__trip q-pa-md">
      <div class="today__trip-name">{{ tr.routeNumber }} • {{ tr.name }}</div>
      <div class="today__coupling q-pt-md">
        <router-link :to="couplingLink(tr.id, 'detach')" class="today__coupling-link q-px-md">{{
          t('Отцепка')
        }}</router-link>
        <router-link :to="couplingLink(tr.id, 'attach')" class="today__coupling-link q-px-md">{{
          t('Прицепка')
        }}</router-link>
      </div>
    </div>

    <ErrorBox v-if="error" :error="error" :retry="load" class="today__error q-py-sm q-px-md" />
    <LoadSpinner v-if="busy.active.value" />

    <!-- отметка отправления или прибытия: календарь во весь экран, без заголовка -->
    <CalendarDialog
      v-model="markTime"
      :show="marking !== null"
      with-time
      :label="marking ? 'Дата отправления' : 'Дата прибытия'"
      :running="markRunning"
      :ok-text="fixing ? 'Сохранить время' : 'Подтвердить'"
      @update:show="(v) => !v && (marking = null)"
      @confirm="confirmMark"
    />
    <!-- отметка готовности рейса за ЛНП и её отмена — с подтверждением -->
    <BottomSheet
      :show="readyAsk !== null"
      :title="readyAsk ? t('Отметить готовность рейса?') : t('Отменить готовность рейса?')"
      @update:show="(v) => !v && (readyAsk = null)"
    >
      <div class="today__sheet-text">
        <span>{{
          readyAsk
            ? t('После отметки готовности можно отметить отправление.')
            : t('Пока готовность не отмечена, отправление не отмечается.')
        }}</span>
      </div>
      <template #buttons>
        <q-btn
          unelevated
          outline
          no-caps
          color="ink"
          no-wrap
          class="today__sheet-btn zs-pwa-btn zs-soft-border"
          :label="t('Отмена')"
          @click="readyAsk = null"
        />
        <q-btn
          unelevated
          no-caps
          color="primary"
          no-wrap
          class="today__sheet-btn zs-pwa-btn"
          :loading="markRunning"
          :label="readyAsk ? t('Отметить готовность') : t('Отменить готовность')"
          @click="confirmReady"
        />
      </template>
    </BottomSheet>
    <!-- отмена плана — с подтверждением -->
    <BottomSheet
      :show="cancelling !== null"
      :title="t('Отменить план?')"
      @update:show="(v) => !v && (cancelling = null)"
    >
      <!-- операция и вагон — жирным; место и время, пояснение — каждое с новой строки -->
      <div v-if="cancelling" class="today__sheet-text">
        <b><ChangeTitle :change="cancelling" /></b>
        <span>{{ planWhere(cancelling) }}</span>
        <span>{{ t('План останется в списке, его можно вернуть.') }}</span>
        <!-- что будет мешать планам вагона после отмены -->
        <ErrorBox v-if="cancelProblemsError" :error="cancelProblemsError" />
        <WagonProblemList :rows="cancelProblems" title="После этого действия будут проблемы:" />
      </div>
      <template #buttons>
        <q-btn
          unelevated
          outline
          no-caps
          color="ink"
          no-wrap
          class="today__sheet-btn zs-pwa-btn zs-soft-border"
          :label="t('Не отменять')"
          @click="cancelling = null"
        />
        <q-btn
          unelevated
          no-caps
          color="primary"
          no-wrap
          class="today__sheet-btn zs-pwa-btn"
          :loading="markRunning"
          :label="t('Отменить план')"
          @click="confirmCancel"
        />
      </template>
    </BottomSheet>
    <!-- возврат плана: лист открывается, только если есть что показать, иначе план возвращается сразу -->
    <BottomSheet :show="restoring !== null" :title="t('Вернуть план?')" @update:show="(v) => !v && (restoring = null)">
      <div v-if="restoring" class="today__sheet-text">
        <b><ChangeTitle :change="restoring.change" /></b>
        <span>{{ planWhere(restoring.change) }}</span>
        <ErrorBox v-if="restoring.error" :error="restoring.error" />
        <WagonProblemList :rows="restoring.rows" title="После этого действия будут проблемы:" />
      </div>
      <template #buttons>
        <q-btn
          unelevated
          outline
          no-caps
          color="ink"
          no-wrap
          class="today__sheet-btn zs-pwa-btn zs-soft-border"
          :label="t('Не возвращать')"
          @click="restoring = null"
        />
        <q-btn
          unelevated
          no-caps
          color="primary"
          no-wrap
          class="today__sheet-btn zs-pwa-btn"
          :loading="markRunning"
          :label="t('Вернуть план')"
          @click="confirmRestore"
        />
      </template>
    </BottomSheet>
    <!-- отмена выполнения или подтверждения — с подтверждением; не последний факт поезда — почему нельзя и что
         сначала отменить -->
    <BottomSheet :show="undoing !== null" :title="undoTitle" @update:show="(v) => !v && (undoing = null)">
      <div v-if="undoing" class="today__sheet-text">
        <b><ChangeTitle :change="undoing" /></b>
        <span>{{ planWhere(undoing) }}</span>
        <template v-if="undoBlockers">
          <span class="q-mt-sm">{{ t('После этого вагон ещё прицепляли или отцепляли.') }}</span>
          <span>{{ t('Сначала отмените, начиная с последней:') }}</span>
          <span v-for="b in undoBlockers" :key="changeKey(b)">• <ChangeTitle :change="b" /> — {{ planWhere(b) }}</span>
        </template>
        <span v-else>{{
          !isFactRow(undoing)
            ? t('Отметка выполнения удаляется, план снова ожидает.')
            : isSeq(undoing)
              ? t('Порядок и нумерация удаляются.')
              : t('Прицепка или отцепка удаляется.')
        }}</span>
        <ErrorBox v-if="undoProblemsError" :error="undoProblemsError" />
        <WagonProblemList :rows="undoProblems" title="После этого действия будут проблемы:" />
      </div>
      <template #buttons>
        <q-btn
          v-if="undoBlockers"
          unelevated
          no-caps
          color="primary"
          no-wrap
          class="today__sheet-btn zs-pwa-btn"
          :label="t('Понятно')"
          @click="undoing = null"
        />
        <template v-else>
          <q-btn
            unelevated
            outline
            no-caps
            color="ink"
            no-wrap
            class="today__sheet-btn zs-pwa-btn zs-soft-border"
            :label="t('Не отменять')"
            @click="undoing = null"
          />
          <q-btn
            unelevated
            no-caps
            color="primary"
            no-wrap
            class="today__sheet-btn zs-pwa-btn"
            :loading="markRunning"
            :label="t('Отменить')"
            @click="confirmUndo"
          />
        </template>
      </template>
    </BottomSheet>
  </PwaPage>
</template>

<script setup lang="ts">
import { date, Notify } from 'quasar'
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { useRouter } from 'vue-router'

import { fetchLnpTrips } from '@/api/session'
import type { UserTrip } from '@/api/session'
import UserName from '@/shared/components/UserName.vue'
import type { PlanProblem, CompositionChange } from '@/api/composition'
import { cancelChangePlan, changeStation, fetchJournalProblems, restoreChangePlan, undoChange } from '@/api/composition'
import type { TripRow, TripCrew } from '@/api/trips'
import {
  cancelArrival,
  cancelDeparture,
  fetchTripRouteCrew,
  fetchTrips,
  markArrival,
  markDeparture,
  markTripReady,
  retimeArrival,
  retimeDeparture,
} from '@/api/trips'
import { t } from '@/boot/i18n'
import ChangeTitle from '@/shared/trains/ChangeTitle.vue'
import { loadProblems, useJournalProblems } from '@/shared/trains/useWagonProblems'
import WagonProblemList from '@/shared/trains/WagonProblemList.vue'
import { bus } from '@/shared/bus'
import { dictManager } from '@/shared/dict/DictManager'
import { provideBusy } from '@/shared/busy'
import DictBadge from '@/shared/components/DictBadge.vue'
import ErrorBox from '@/shared/components/ErrorBox.vue'
import type { ShownError } from '@/shared/errors'
import { formError, notifyError, shownError } from '@/shared/errors'
import LoadSpinner from '@/shared/components/LoadSpinner.vue'
import { formatClock, formatDateTime, formatDay, isoDateTime } from '@/shared/format'
import { isOnline } from '@/shared/network'
import { loadCached } from '@/shared/offline/cache'
import { CrewDuty, LocationType, RoleType, TripStatus } from '@/shared/constants/systemDicts'
import { TripRouteWagonKind, TripRouteWagonPlanStatus } from '@/shared/constants/TripRouteWagonChange'
import { byJournal, changeKey, isSeq, isWaiting, laterFactsOfWagon } from '@/shared/trains/trainJournal'
import { currentUser, hasRole, loadCurrentUser } from '@/shared/user'
import { crewNorm } from '@/shared/trips/crewNorm'
import ReadinessChip from '@/shared/components/ReadinessChip.vue'
import { ReadinessLevel } from '@/shared/constants/ReadinessLevel'
import { delayText, markEditable, useNow } from '@/shared/trips/tripTimes'
import BottomSheet from '../components/BottomSheet.vue'
import CalendarDialog from '../components/CalendarDialog.vue'
import SoftLink from '@/shared/components/form/SoftLink.vue'
import PwaPage from '../components/PwaPage.vue'
import { lnpTripId, lnpTrips, showOtherTrip } from './homeState'

/**
 * Главный экран мобильной части «Рейс»: текущий рейс пользователя — без заявок (они на вкладке «Заявки»):
 * - у начальника поезда — листы: выполняющийся рейс (нет его — последний выполненный) и все запланированные;
 * - у начальника поезда в карточке рейса в плане — «Отметить готовность рейса» над отправлением (до отметки отправление
 *   не отмечается), отмена — ссылкой;
 * - у начальника поезда в карточке рейса — плановые прицепки и отцепки, клики по отправлению и прибытию отмечают их,
 *   ниже — карточка бригады с ответственными и составом;
 * - мастер депо и администратор — рейсы в пути с переходом к отцепке и прицепке.
 * Без связи показываются сохранённые на телефоне данные.
 */

const user = computed(() => currentUser.value)
const isLnp = computed(() => hasRole(user.value, RoleType.LNP))
// листы: у начальника поезда — его рейсы, у остальных один — текущий или, по ссылке, соседний
const pages = computed<UserTrip[]>(() => {
  if (isLnp.value) return lnpTrips.value
  const one = (showOtherTrip.value && user.value?.otherTrip) || user.value?.trip
  return one ? [one] : []
})
// открытый лист: выбранный листанием, иначе текущий рейс пользователя, иначе первый
const trip = computed(
  () =>
    pages.value.find((x) => x.id === lnpTripId.value) ??
    pages.value.find((x) => x.id === user.value?.trip?.id) ??
    pages.value[0] ??
    null,
)
// шрифт плитки отмеченного отправления или прибытия — цветом шрифта плашки состояния рейса «выполнен»
const markedStyle = computed(() => {
  const done = dictManager.getRec('TripState', TripStatus.DONE)
  return { color: done?.fg as string | undefined }
})
const pageIndex = computed(() => pages.value.findIndex((x) => x.id === trip.value?.id))

// высота названия рейса открытого листа, пикселей. Кружки листания — вне листов (лист обрезает всё за своим краем):
// их место — отступ панели, название и половина промежутка до плашки состояния
const nameHeight = ref(0)
const turnsStyle = computed(() => ({ top: `calc(${nameHeight.value}px + 1.2rem)` }))

const openPage = (id: string | number) => (lnpTripId.value = Number(id))
function turnPage(step: number) {
  const page = pages.value[pageIndex.value + step]
  if (page) openPage(page.id)
}

// повторное нажатие на вкладку «Рейс»: следующий лист, после последнего — первый
function nextPage() {
  const page = pages.value[(pageIndex.value + 1) % pages.value.length]
  if (pages.value.length > 1 && page) openPage(page.id)
}

// рейс, на который переключает ссылка; у начальника поезда ссылки нет — он листает
const switchTo = computed(() =>
  isLnp.value ? null : ((showOtherTrip.value ? user.value?.trip : user.value?.otherTrip) ?? null),
)
const switchText = computed(() =>
  switchTo.value?.tripStatusType === TripStatus.DONE ? 'Показать предыдущий рейс' : 'Показать следующий рейс',
)

const router = useRouter()

const stale = ref(false)
const error = ref<ShownError | null>(null)
const crew = shallowRef<TripCrew | null>(null)
const norm = computed(() => (crew.value ? crewNorm(crew.value) : null))
/** Уровень плашки «Проводники не по норме», как в составе: без единого проводника в бригаде — неустранимая проблема. */
const normLevel = computed(() =>
  crew.value?.crew.some((m) => m.crewDutyType === CrewDuty.CONDUCTOR)
    ? ReadinessLevel.PROBLEM
    : ReadinessLevel.CRITICAL,
)

/** Проводников в бригаде рейса. */
const conductorCount = computed(() => crew.value?.crew.filter((m) => m.crewDutyType === CrewDuty.CONDUCTOR).length ?? 0)
/** Вагоны поезда рейса, за которые никто из бригады не отвечает. */
const noResponsible = computed(() => {
  const n = norm.value
  if (!n || !crew.value) return 0
  const covered = new Set(crew.value.crew.flatMap((m) => m.wagons))
  return n.wagons.filter((w) => !covered.has(w.number)).length
})

// сотрудник бригады на должности; нет — undefined («не назначен»)
const member = (duty: number) => crew.value?.crew.find((x) => x.crewDutyType === duty)

/**
 * Состояние текущего маршрута рейса открытого листа — по его отметкам: не отправлен — план, отправлен — в пути, прибыл —
 * выполнен; отменённый рейс — отменён. Отметки относятся к маршруту рейса, а не ко всему рейсу.
 */
const routeState = computed(() => {
  const tr = trip.value
  if (!tr) return null
  if (tr.tripStatusType === TripStatus.CANCELLED) return TripStatus.CANCELLED
  if (tr.arrivedDt) return TripStatus.DONE
  return tr.departedDt ? TripStatus.IN_PROGRESS : TripStatus.PLANNED
})
// отправление и прибытие отмечают начальник поезда и администратор; нужна связь
const isChief = computed(
  () => (trip.value?.crewDutyType === CrewDuty.LNP || hasRole(user.value, RoleType.ADMIN)) && isOnline.value,
)
// ЛНП отметил готовность рейса; формирование не загружено (не ЛНП рейса) — неизвестно, проверяет сервер
const lnpReady = computed(() =>
  crew.value ? crew.value.ready.some((r) => r.roleType === RoleType.LNP && r.ready) : null,
)
// готовность за ЛНП отмечает начальник поезда рейса в плане; нужна связь
const readyShown = computed(
  () =>
    trip.value?.crewDutyType === CrewDuty.LNP &&
    routeState.value === TripStatus.PLANNED &&
    !!crew.value &&
    isOnline.value,
)
// отправление — после отметки готовности ЛНП
const canDepart = computed(() => isChief.value && routeState.value === TripStatus.PLANNED && lnpReady.value !== false)
const canArrive = computed(() => isChief.value && routeState.value === TripStatus.IN_PROGRESS)

// отметку можно исправить или отменить 10 минут после неё; выполненный рейс остаётся текущим, пока нет нового
const now = useNow()
const fixDeparture = computed(() => canArrive.value && markEditable(trip.value?.departureMarkedDt, now.value))
const fixArrival = computed(
  () => isChief.value && routeState.value === TripStatus.DONE && markEditable(trip.value?.arrivalMarkedDt, now.value),
)

const couplingLink = (id: number, kind: string) => ({ name: 'pwa-trip-coupling', params: { id, kind } })

// рейсы в пути для отцепки и прицепки: у мастера сервер ограничивает их станцией депо, администратору видны все
const depotTrips = shallowRef<TripRow[]>([])
// у рейса в пути — маршрут рейса в пути: к нему прицепляют и от него отцепляют
const depotRoutes = computed(() =>
  depotTrips.value.flatMap((tr) => tr.tripRoutes.filter((r) => r.tripStatusType === TripStatus.IN_PROGRESS)),
)

// отметка: true — отправление, false — прибытие, null — лист закрыт
const marking = ref<boolean | null>(null)
const markTime = ref<string | null>(null)
const markError = ref<ShownError | null>(null)
const markRunning = ref(false)

// исправляется время уже сделанной отметки
const fixing = ref(false)

/**
 * Почему отправление или прибытие сейчас не отметить — те же проверки, что на сервере, по формированию рейса; можно —
 * пусто. Формирование не загружено (не ЛНП рейса) — проверяет сервер.
 */
function markBlock(depart: boolean): string {
  const c = crew.value
  if (!c) return ''
  if (!depart) {
    const waiting = numbersOf(plannedChanges.value)
    return waiting.length
      ? t('Отметьте или отмените плановые изменения состава рейса: {list}', { list: waiting.join(', ') })
      : ''
  }
  if (c.pending.length > 0) {
    return t('Отметьте или отмените плановые изменения состава до отправления: {list}', {
      list: numbersOf(c.pending).join(', '),
    })
  }
  const riding = c.wagons.filter((w) => w.riding)
  if (riding.length === 0) return t('В составе маршрута рейса нет вагонов')
  const away = riding
    .filter((w) => w.locationType !== LocationType.STATION || w.place !== c.tripRoute.departureStation)
    .map((w) => w.number)
  if (away.length > 0) return t('Вагоны не на станции отправления: {list}', { list: away.join(', ') })
  if (!member(CrewDuty.LNP) || !member(CrewDuty.PEM)) return t('Не назначены начальник поезда и ПЭМ')
  if (lnpReady.value === false) return t('ЛНП не отметил готовность рейса')
  return ''
}

/** Номера вагонов записей без повторов. */
const numbersOf = (list: CompositionChange[]) => [
  ...new Set(list.flatMap((c) => (c.wagon ? [c.wagon.number] : c.tripRouteWagonChangeItem.map((x) => x.wagon.number)))),
]

/** Отметить отправление или прибытие: сначала проверки — не прошли, ошибка в карточке рейса, окно даты не открывается. */
function openMark(depart: boolean) {
  const block = markBlock(depart)
  if (block) {
    markError.value = formError(block)
    return
  }
  markTime.value = date.formatDate(new Date(), 'YYYY-MM-DDTHH:mm')
  markError.value = null
  fixing.value = false
  marking.value = depart
}

/** Время отметки: не позже текущего, прибытие — позже отправления; не так — текст ошибки. */
function timeBlock(): string {
  const at = new Date(markTime.value!).getTime()
  if (at > Date.now()) return t('Укажите время не позже текущего')
  const departed = trip.value?.departedDt
  if (marking.value === false && departed && at <= Date.parse(departed))
    return t('Прибытие должно быть позже отправления')
  return ''
}

// ожидающие планы рейса ЛНП: из формирования рейса
const plannedChanges = computed(() => (crew.value?.changes ?? []).filter(isWaiting))
/** Ожидающие планы до отправления, которых нет среди планов рейса: вне рейса раньше отправления — строками плана. */
const pendingChanges = computed(() => {
  const own = new Set(plannedChanges.value.map(changeKey))
  return (crew.value?.pending ?? []).filter((c) => !own.has(changeKey(c)))
})

// отменённые планы рейса — строками с кнопкой «Вернуть план»
const isCancelled = (c: CompositionChange) => c.planStatus === TripRouteWagonPlanStatus.CANCELLED
const isDone = (c: CompositionChange) => c.planStatus === TripRouteWagonPlanStatus.DONE
/** Строка — выполненная без плана прицепка или отцепка рейса (факт). */
const isFactRow = (c: CompositionChange) => c.kind === TripRouteWagonKind.FACT
/** Факт, который отменяет «Отменить»: у факта — он сам, у подтверждённого плана — отработавший его факт. */
const undoFact = (c: CompositionChange) => (isFactRow(c) ? c.id : c.fact)

/** Факт строки — последний у поезда: «Отменить» доступна. */
/** Более поздние факты того же вагона в рейсе — от последнего; факта строки нет в данных — пусто. */
function blockersOf(c: CompositionChange): CompositionChange[] {
  const facts = (crew.value?.changes ?? []).filter(isFactRow)
  const fact = facts.find((x) => x.id === undoFact(c))
  return fact ? laterFactsOfWagon(facts, fact) : []
}

/** «Отменить» доступна: после факта строки у этого вагона нет других прицепок и отцепок. */
const undoLast = (c: CompositionChange) => blockersOf(c).length === 0

// план, отмену которого подтверждают; null — лист закрыт
const cancelling = ref<CompositionChange | null>(null)
// подтверждённый план, отмену подтверждения которого подтверждают; null — лист закрыт
const undoing = ref<CompositionChange | null>(null)

/** Что мешает отменить: более поздние факты того же вагона, от последнего; ничего — null, отменить можно. */
const undoBlockers = computed<CompositionChange[] | null>(() => {
  const c = undoing.value
  if (!c) return null
  const list = blockersOf(c)
  return list.length > 0 ? list : null
})

// что будет мешать планам вагона после отмены плана и после удаления факта — в листах подтверждения
const { rows: cancelProblems, error: cancelProblemsError } = useJournalProblems(() =>
  cancelling.value ? { change: cancelling.value, action: 'cancel' } : null,
)
const { rows: undoProblems, error: undoProblemsError } = useJournalProblems(() => {
  const c = undoing.value
  const fact = c && !undoBlockers.value ? undoFact(c) : null
  return c && fact !== null ? { change: { id: fact }, action: 'undo' } : null
})
const undoTitle = computed(() => {
  const c = undoing.value
  if (!c) return ''
  if (undoBlockers.value) return t('Отменить пока нельзя')
  return isFactRow(c) ? t('Отменить выполнение?') : t('Отменить подтверждение?')
})
// отменённый план, возврат которого подтверждают, с предупреждениями; null — лист закрыт
const restoring = shallowRef<{ change: CompositionChange; rows: PlanProblem[]; error: ShownError | null } | null>(null)

/** Есть ли у строки кнопки: подтверждённый — отменить подтверждение, отменённый — вернуть, ожидающий — отменить. */
function planButtons(c: CompositionChange): boolean {
  // «Отменить» — всегда при правах; не последний факт поезда — при нажатии объяснение, что сначала отменить
  if (isFactRow(c)) return c.canUndo
  if (isDone(c)) return c.canUndo && c.fact !== null
  return isCancelled(c) ? c.canRestore : c.canCancel
}
/** Подтверждённые планы рейса в списке: факт такого плана показан строкой плана. */
const shownDone = computed(() => new Set((crew.value?.done ?? []).map(changeKey)))

/**
 * Строки: ожидающие, подтверждённые и отменённые планы рейса, ожидающие планы до отправления (вне рейса) и выполненные
 * прицепки и отцепки рейса — факты без плана или с планом не этого рейса (факт плана рейса показан строкой своего
 * плана) — по времени.
 */
const planRows = computed(() =>
  [
    ...plannedChanges.value,
    ...pendingChanges.value,
    ...(crew.value?.done ?? []),
    ...(crew.value?.cancelled ?? []),
    ...(crew.value?.changes ?? []).filter(
      (c) =>
        isFactRow(c) &&
        (c.tripRouteWagonChangePlan === null || !shownDone.value.has(changeKey({ id: c.tripRouteWagonChangePlan }))),
    ),
  ].sort((a, b) => byJournal({ ...a, dt: rowTime(a) }, { ...b, dt: rowTime(b) })),
)

/** «Караганда, 23 дек, в 21:32». */
function planWhere(c: CompositionChange): string {
  const where = dictManager.getValue('Station', changeStation(c))
  const d = new Date(c.dt)
  const at = { where, date: formatDay(d), time: formatClock(d) }
  // ручная (без плана) — станция и время факта; у плана — его время с пометкой «(по плану)»
  return isFactRow(c) ? t('{where}, {date}, в {time}', at) : t('{where}, {date}, в {time} (по плану)', at)
}

/**
 * Состояние строки плана: «выполнено 21.12 23:00» (время факта), «отменено», «просрочен», «не подтверждён»; у ручной
 * (без плана) — пусто: время уже во второй строке.
 */
function statusText(c: CompositionChange): string {
  if (isFactRow(c)) return ''
  if (isDone(c)) return t('выполнено {time}', { time: formatDateTime(rowTime(c)) })
  if (isCancelled(c)) return t('отменено')
  return c.overdue ? t('просрочен') : t('не подтверждён')
}

function statusClass(c: CompositionChange): string {
  if (isFactRow(c) || isDone(c)) return 'today__plan-done'
  if (isCancelled(c)) return 'today__plan-cancelled'
  return c.overdue ? 'today__plan-overdue' : 'today__plan-waiting'
}

/**
 * Время строки: у подтверждённого плана — фактическое время отработавшего его факта (по нему и порядок отмены), у
 * остальных — своё. Факта нет в данных рейса — плановое.
 */
function rowTime(c: CompositionChange): string {
  if (!isDone(c) || c.fact === null) return c.dt
  return (crew.value?.changes ?? []).find((x) => x.id === c.fact)?.dt ?? c.dt
}

// отменить план — кнопкой в строке, без окна: строка остаётся отменённым планом с кнопкой «Вернуть план»
async function cancelPlan(c: CompositionChange) {
  markRunning.value = true
  try {
    await cancelChangePlan(c)
    await load()
  } catch (e) {
    notifyError(e)
  } finally {
    markRunning.value = false
  }
}

/** Подтверждённая отмена плана: лист закрывается после отмены. */
async function confirmCancel() {
  const c = cancelling.value
  if (!c) return
  await cancelPlan(c)
  cancelling.value = null
}

/** Подтверждённая отмена подтверждения: факт удаляется, план снова ожидает; ошибка — всплывашкой. */
async function confirmUndo() {
  const c = undoing.value
  const fact = c ? undoFact(c) : null
  if (!c || fact === null) return
  markRunning.value = true
  try {
    await undoChange({ id: fact })
    undoing.value = null
    await load()
  } catch (e) {
    notifyError(e)
  } finally {
    markRunning.value = false
  }
}

// вернуть отменённый план: есть предупреждения — сначала лист с ними
async function restorePlan(c: CompositionChange) {
  markRunning.value = true
  let rows: PlanProblem[] = []
  let problemsError: ShownError | null = null
  try {
    rows = await loadProblems(() => fetchJournalProblems(c, 'restore'))
  } catch (e) {
    problemsError = shownError(e)
  }
  markRunning.value = false
  if (rows.length > 0 || problemsError) restoring.value = { change: c, rows, error: problemsError }
  else await doRestore(c)
}

/** Подтверждённый возврат плана: лист закрывается после возврата. */
async function confirmRestore() {
  const r = restoring.value
  if (!r) return
  await doRestore(r.change)
  restoring.value = null
}

// ошибка возврата — всплывашкой
async function doRestore(c: CompositionChange) {
  markRunning.value = true
  try {
    await restoreChangePlan(c)
    await load()
  } catch (e) {
    notifyError(e)
  } finally {
    markRunning.value = false
  }
}

// ошибка отметки — в карточке рейса: окно даты закрывается, ошибок в нём не бывает
async function confirmMark() {
  const current = trip.value
  if (!current) return
  const block = timeBlock()
  if (block) {
    marking.value = null
    markError.value = formError(block)
    return
  }
  markRunning.value = true
  markError.value = null
  try {
    const value = isoDateTime(new Date(markTime.value!))
    if (fixing.value) await (marking.value ? retimeDeparture : retimeArrival)(current.tripRoute, value)
    else if (marking.value) await markDeparture(current.tripRoute, value)
    else await markArrival(current.tripRoute, value)
    marking.value = null
    await loadCurrentUser(true)
    await load()
  } catch (e) {
    marking.value = null
    markError.value = shownError(e)
  } finally {
    markRunning.value = false
  }
}

function openFix(depart: boolean) {
  const time = depart ? trip.value?.departedDt : trip.value?.arrivedDt
  markTime.value = date.formatDate(time ? new Date(time) : new Date(), 'YYYY-MM-DDTHH:mm')
  markError.value = null
  fixing.value = true
  marking.value = depart
}

// готовность рейса за ЛНП: true — отметить, false — отменить, null — лист закрыт
const readyAsk = ref<boolean | null>(null)

/** Подтверждённая отметка или отмена готовности: лист закрывается; ошибка — всплывашкой. */
async function confirmReady() {
  const current = trip.value
  const ready = readyAsk.value
  if (!current || ready === null) return
  markRunning.value = true
  try {
    await markTripReady(current.tripRoute, RoleType.LNP, ready)
    readyAsk.value = null
    bus.emit('state-refresh')
    await load()
  } catch (e) {
    notifyError(e)
  } finally {
    markRunning.value = false
  }
}

// отменить отметку — кнопкой под панелью рейса, без окна; ошибка — всплывашкой
async function cancelMark(depart: boolean) {
  const current = trip.value
  if (!current) return
  markRunning.value = true
  try {
    await (depart ? cancelDeparture : cancelArrival)(current.tripRoute)
    Notify.create({ message: depart ? t('Отправление отменено') : t('Прибытие отменено'), position: 'bottom' })
    await loadCurrentUser(true)
    await load()
  } catch (e) {
    notifyError(e)
  } finally {
    markRunning.value = false
  }
}

// общее ожидание страницы: спиннер на месте содержимого — на всю цепочку загрузок
const busy = provideBusy()

async function load() {
  error.value = null
  try {
    await busy.run(async () => {
      const [u] = await Promise.all([loadCurrentUser(), dictManager.prepareDicts('WagonType', 'Station')])
      if (hasRole(u, RoleType.LNP)) {
        const cached = await loadCached('lnp-trips', fetchLnpTrips)
        lnpTrips.value = cached.data
      }
      await loadCrew()
      if (hasRole(u, RoleType.MASTER) || hasRole(u, RoleType.ADMIN)) {
        const filter = { route: null, station: null, from: null, to: null, states: [TripStatus.IN_PROGRESS] }
        depotTrips.value = (await loadCached('depot-trips', () => fetchTrips(filter, null))).data
      }
    })
  } catch (e) {
    error.value = shownError(e)
  }
}

// формирование показанного рейса — начальнику поезда этого рейса
async function loadCrew() {
  const shown = trip.value
  crew.value = null
  if (shown?.crewDutyType !== CrewDuty.LNP) return
  const cached = await loadCached(`crew:${shown.tripRoute}`, () => fetchTripRouteCrew(shown.tripRoute))
  // пока загружалось, открыли другой лист
  if (trip.value?.id !== shown.id) return
  crew.value = cached.data
  // без связи — сохранённая на телефоне копия
  stale.value = cached.stale
}

// переключили рейс — формирование другого рейса; ошибка отметки относится к прежнему
watch(
  () => trip.value?.id,
  () => {
    markError.value = null
    void loadCrew().catch((e: unknown) => (error.value = shownError(e)))
  },
)

const onRefresh = () => void load()
bus.on('connection-restored', onRefresh)
bus.on('pwa-trip-next', nextPage)
onBeforeUnmount(() => {
  bus.off('pwa-trip-next', nextPage)
  bus.off('connection-restored', onRefresh)
})

// загрузка — сразу в setup: спиннер виден с первой отрисовки
void load()
</script>

<style scoped lang="scss">
.today__pages {
  position: relative;
}

// для наблюдения за высотой названия
.today__trip-name {
  position: relative;
}

// полоса кружков листания — от края до края экрана (на боковые отступы страницы q-px-sm шире листа): за краем
// кружки обрезаются и не расширяют страницу
.today__turns {
  position: absolute;
  right: -0.5rem;
  left: -0.5rem;
  z-index: 4;
  height: 2.6rem;
  overflow: hidden;
  transform: translateY(-50%);
  pointer-events: none;
}

// кружок задвинут за край экрана
.today__turn {
  position: absolute;
  top: 50%;
  transform: translateY(-50%);
  opacity: 0.9;
  pointer-events: auto;

  &--prev {
    left: -0.4rem;
  }

  &--next {
    right: -0.2rem;
  }
}

// листы без своих фона и отступов: оформление — у карточек внутри
.today__sheets {
  flex: none;
  background: transparent;
}

.today__sheet {
  display: flex;
  flex-direction: column;
  gap: 1rem;
}

.today__trip {
  display: flex;
  flex-direction: column;
  gap: 0.8rem;
  border: 0.0625rem solid $zs-border;
  border-radius: 0.4rem;
  background: #fff;
}

.today__trip-head {
  display: flex;
  flex-direction: column;
  gap: 0.3rem;
}

.today__trip-badges {
  display: flex;
  font-size: 0.8rem;
}

.today__trip-name {
  font-size: 0.9rem;
  font-weight: 600;
  line-height: 1.3;
}

.today__tiles {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 0.6rem;
}

.today__tile {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 0.1rem;
  border: 0.0625rem solid transparent;
  border-radius: 0.3rem;
  background: $zs-row-selected-bg;
  color: inherit;
  font: inherit;
  text-align: left;

  // плитка, по которой сейчас отмечается отправление или прибытие. Недоступную плитку не делаем disabled:
  // Quasar глобально бледнит всё с атрибутом disabled, а текст отметки должен оставаться обычным
  &--action {
    border-color: $primary;
    cursor: pointer;
  }
}

.today__coupling {
  display: flex;
  gap: 0.5rem;
  border-top: 0.0625rem solid $zs-border;
}

// ссылка, оформленная кнопкой: высотой и шрифтом — как кнопки телефона (zs-pwa-btn)
.today__coupling-link {
  display: flex;
  flex: 1;
  align-items: center;
  justify-content: center;
  min-height: var(--zs-pwa-btn-height);
  border: 0.0625rem solid $primary;
  border-radius: 0.4rem;
  color: $primary;
  font-size: 1rem;
  font-weight: 600;
  text-align: center;
  text-decoration: none;
}

.today__tile-key {
  color: $zs-text-muted;
  font-size: 0.8rem;
}

// у плиток отправления и прибытия подпись — цветом времени
.today__tile--time .today__tile-key {
  color: inherit;
}

.today__tile-value {
  font-size: 1.1rem;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

.today__crew {
  display: flex;
  flex-direction: column;
  gap: 0.5rem;
}

.today__crew-card {
  display: flex;
  flex-direction: column;
  gap: 0.8rem;
  border: 0.0625rem solid $zs-border;
  border-radius: 0.4rem;
  background: #fff;
}

.today__crew-attrs {
  display: grid;
  flex: 1;
  grid-template-columns: auto 1fr;
  gap: 0.4rem 0.8rem;
  align-items: center;
  min-width: 0;
  font-size: 0.9rem;
}

// подпись строки, значение которой переносится: по верху значения, а не по центру
.today__crew-top {
  align-self: start;
}

.today__error {
  border-radius: 0.3rem;
  background: $zs-error-bg;
  color: $zs-error-fg;
  font-size: 0.8rem;
}

.today__tile-delay {
  color: $zs-text-muted;
  font-size: 0.8rem;
}

.today__switch {
  align-self: flex-end;
}

// «Отменить готовность рейса» — вплотную к плашке состояния над ней: промежуток карточки (0.8rem) снят
.today__ready-undo {
  margin-top: -0.8rem;
}

// над планами — разделитель, как над «Отцепка» / «Прицепка»
.today__plans {
  display: flex;
  flex-direction: column;
  gap: 0.4rem;
  border-top: 0.0625rem solid $zs-border;
}

// слева операция двумя строками, справа кнопки; выровнены по верху
.today__plan {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 0.6rem;
}

.today__plan-text {
  display: flex;
  flex-direction: column;
  min-width: 0;
  font-size: 0.9rem;
}

.today__plan-what {
  font-weight: 600;
}

.today__plan-where {
  color: $zs-text-muted;
  font-size: 0.8rem;
}

.today__plan-done {
  color: $zs-ok-fg;
  font-weight: 600;
}

.today__plan-waiting {
  color: $zs-text-muted;
  font-weight: 600;
}

.today__plan-cancelled {
  color: $zs-text-muted;
  font-weight: 600;
}

// текст листа подтверждения: строки друг под другом
.today__sheet-text {
  display: flex;
  flex-direction: column;
  gap: 0.2rem;
}

// кнопки листа — по своему тексту, в одну строку; свободное место делят поровну
.today__sheet-btn {
  flex: 1 1 auto;
}

.today__plan-overdue {
  color: $zs-error-fg;
  font-weight: 600;
}

// кнопки — друг под другом, одной ширины; скругление — как у соседних кнопок «Отцепка» / «Прицепка»
.today__plan-btns {
  display: flex;
  flex: none;
  flex-direction: column;
  align-items: stretch;
  gap: 0.4rem;
}
</style>
