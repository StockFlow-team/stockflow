import type { SyntheticEvent } from 'react'
import { ApiError } from '@stockflow/api-client'
import type { MovementType, Role } from '../types/stockflow'

export const roleLabels: Record<Role, string> = {
  OWNER: 'Propietario',
  MANAGER: 'Administrador',
  VIEWER: 'Consulta',
}

export const movementLabels: Record<MovementType, string> = {
  IN: 'Entrada',
  OUT: 'Salida',
}

export const pageSize = 10

const locale = 'es-EC'
export const formatNumber = new Intl.NumberFormat(locale).format
export const formatTimestamp = new Intl.DateTimeFormat(locale, {
  dateStyle: 'short', timeStyle: 'short',
}).format

// Calendar dates have no time zone. Keep their day unchanged west of UTC.
const calendar = new Intl.DateTimeFormat(locale, {
  timeZone: 'UTC', day: '2-digit', month: '2-digit', year: 'numeric',
})

export function formatDate(isoDate: string) {
  return calendar.format(new Date(isoDate + 'T00:00:00Z'))
}

export const expiredMessage = 'Tu sesión ha caducado. Inicia sesión nuevamente.'

const errors: Record<number, string> = {
  400: 'Revisa los datos ingresados e inténtalo nuevamente.',
  401: expiredMessage,
  403: 'No tienes permisos para realizar esta operación.',
  404: 'No se encontró el registro solicitado.',
  409: 'La operación entra en conflicto con los datos existentes.',
  422: 'No se pudo procesar la solicitud. Revisa los datos ingresados.',
  429: 'Demasiadas solicitudes. Espera un momento y vuelve a intentarlo.',
  502: 'No se recibió una respuesta válida del servicio.',
  503: 'Servicio no disponible. Inténtalo más tarde.',
  504: 'El servicio tardó demasiado en responder. Actualiza los datos antes de volver a intentarlo.',
}

export function errorMessage(error: unknown) {
  if (error instanceof ApiError) {
    return errors[error.status] ?? 'No se pudo completar la operación. Inténtalo nuevamente.'
  }
  return 'No se pudieron obtener los datos. Revisa tu conexión e inténtalo nuevamente.'
}

// Translate the browser's native feedback without changing field constraints.
export function localizeValidation(event: SyntheticEvent) {
  const field = event.target
  if (!(field instanceof HTMLInputElement)) return
  const validity = field.validity
  let message = 'Ingresa un valor válido.'
  if (validity.badInput && field.type === 'date') message = 'Ingresa una fecha válida.'
  else if (validity.valueMissing) message = 'Completa este campo.'
  else if (validity.typeMismatch && field.type === 'email') message = 'Ingresa un correo electrónico válido.'
  else if (validity.tooShort) message = `Ingresa al menos ${field.minLength} caracteres.`
  else if (validity.tooLong) message = `Ingresa como máximo ${field.maxLength} caracteres.`
  else if (field.type === 'number') {
    message = field.max
      ? `Ingresa un número entero entre ${field.min} y ${field.max}.`
      : `Ingresa un número entero mayor o igual a ${field.min}.`
  }
  field.setCustomValidity(message)
  // Clear the temporary message after the browser has displayed it.
  window.setTimeout(() => field.setCustomValidity(''), 0)
}
